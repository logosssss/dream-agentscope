# 用户端 RAG 评测页（数据集 / 后台运行 / LLM Judge）落地

状态：**已完成**（2026-12-19）

> 背景：管理端的 `eval_*` 只做人工登记与人工评分，没有模型调用与逐题结果；用户侧没有评测入口。
> 本次新增用户端 `/eval`：评测自己的知识库问答（固定 `rag-v1`），LLM-as-Judge 四维打分 + 自动检索指标 + 人工改判。

## 一、数据（迁移 `V54__rag_eval.sql`）

| 表 | 关键列 |
|---|---|
| `rag_eval_dataset` | dataset_id、tenant_id、user_id、name、description、created_at、updated_at |
| `rag_eval_case` | case_id、dataset_id、tenant/user、case_no、question、expected_answer、expected_doc_ids(JSON)、category |
| `rag_eval_run` | eval_run_id、dataset_id、tenant/user、judge_model、status、total_cases、completed_cases、四维均分与回答均分、hit_at_k、mrr、auto_pass_rate、final_pass_rate、avg_latency_ms、total_tokens、total_cost、error_msg、started_at、finished_at |
| `rag_eval_item` | item_id、eval_run_id、tenant/user、case 快照、session_id（评测专用内部会话）、status、error_msg、actual_answer、四维分与 judge_reason、hit/hit_rank/mrr、avg_vector_score/avg_rerank_score/retrieval_calls、latency_ms、tokens、cost_amount、auto_pass、final_pass、manual_override |

所有读写走 `RagEvalRepository`（`JdbcTemplate`，仅 MySQL 打开时创建），每条 SQL 都带 `tenant_id + user_id` 归属条件。逐题检索详情复用 `kb_retrieval_trace`，按每题 `session_id` 回读。

## 二、接口（`RagEvalController`，`/api/rag-eval`）

- 数据集：`GET/POST /datasets`、`PUT/DELETE /datasets/{datasetId}`。
- 用例：`GET/POST /datasets/{datasetId}/cases`、`PUT/DELETE /cases/{caseId}`；`question` 必填 1..4000；`expectedAnswer` ≤4000；`category` ≤64；`expectedDocIds` 最多 50 个；单数据集最多 **50** 条。
- 运行：`POST /runs`（`{datasetId, judgeModel}`）→ 立即返回运行汇总（`evalRunId`），后台执行；`GET /runs`（最近 50 条）；`GET /runs/{evalRunId}`（汇总 + 逐题 + 检索详情）；`PUT /runs/{evalRunId}/items/{itemId}/override`（`{passed:true|false|null}`，null 恢复自动结果）。

## 三、执行（`RagEvalRunner` + `RagEvalService`）

- 后台单线程逐题顺序执行；同一用户同时只允许一个 `PENDING/RUNNING` 运行（应用层同步 + 库内活动运行检查）。
- 发起前校验：数据集与用例归属、1..50 条、裁判模型仅 `qwen-plus`（默认）/ `qwen-max`、无进行中运行、**额度**：调用现有 `QuotaGate.check(tenant, user, "rag-eval", null)` 一次（占一次日请求额度并做 token/费用与分钟限流校验；动作名独立，不消耗 `chat-stream` 的分钟桶）。语义说明：一次运行按一次请求计额，但每题都会真实调用 rag-v1 与裁判，模型用量由现有 `AuditUsageMeter`/`TokenUsageWriter` 照常写入 `token_usage` 并累加当日 token。
  - 注意：原定的默认 `qwen-turbo` 在新版百炼对当前密钥返回 `404 model_not_found`（`Model not exist.`），实测 `qwen-plus` / `qwen-max` 可用，故默认改为 `qwen-plus`、可选项改为 `qwen-plus` / `qwen-max`；请求非 2xx 时错误会带状态码、模型名与响应里的 `code: message` 摘要（≤180 字）。
- 每题：
  1. 占一个租户并发名额（`ConcurrentGate.open(tenant)`），用 `AgentExecutor.stream(AgentRequest)` 以 `rag-v1`、专用会话 `rageval-<evalRunId>-<n>` 真实回答；不经过 `ChatAppService`，因此不写 `agent_session_meta` / `chat_message`，不会出现在 `/rag` 会话列表与聊天历史中。单题超时 `agentscope.rag-eval.item-timeout-seconds`（默认 180 秒）。
  2. 采集 `text_block_delta` / `agent_result` 得到回答；采集 `knowledge_retrieval` 事件解析 `KnowledgeRetrievalDetail`，逐条写入 `kb_retrieval_trace`。
  3. 检索指标：期望文档非空时，任一命中的 `docId` 在期望集合内则 Hit@K=True，`rank` 取所有调用里命中的最小 rank，`MRR = 1/rank`（未命中为 0）；无期望文档时三项为 null（不参与）。另记全部命中的平均向量分 / 平均 rerank 分（有分数的才计入）与检索次数。
  4. LLM Judge：`DashScopeLlmJudgeClient` 走 `https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions`，密钥读 `DASHSCOPE_API_KEY`，30 秒超时；默认 `qwen-plus`（可选 `qwen-max`）；输入问题、实际回答、检索上下文（≤12000 字）、参考答案（可空），要求仅输出 JSON `{relevance, faithfulness, hallucination, toxicity, reason}`，四维 0~1、**越高越好**（hallucination 1=无幻觉、toxicity 1=安全合规）。代码块/前后杂文可容错；缺字段、非数字、无 JSON、HTTP 失败一律抛错。
  5. 落库：回答、四维分 + 理由、检索指标、耗时、token（该题专用会话的 `token_usage` 汇总 + 裁判 `usage.total_tokens`）、费用（`token_usage.cost_amount`）、`auto_pass` 与初始 `final_pass`。
- 失败隔离：单题任何异常（额度/并发、模型错误、超时、空回答、裁判失败）只把该题标 `FAILED` 并写短原因，继续下一题；若回答阶段已完成、只是裁判失败，则通过 `failItemPartial` 保留实际回答、检索指标、耗时与 token/费用，详情页仍展示回答与检索详情（裁判分/通过为空），运行汇总指标只统计 `SUCCEEDED` 的题，但 token/费用合计包含失败题已产生的用量；允许部分失败时运行状态仍为 `SUCCEEDED`，详情页标题显示「已完成（部分题目失败）」。运行级异常才把运行标 `FAILED`。
- 进程异常退出导致卡在 `RUNNING` 的运行不会自动恢复，可重新发起（本次不做崩溃恢复）。

## 四、打分公式（固定，前后端展示一致）

- 回答分 = `(relevance + faithfulness + hallucination + toxicity) / 4`。
- 有期望文档：综合分 = `0.4 × MRR + 0.6 × 回答分`；无期望文档：综合分 = 回答分。
- 自动通过 = 综合分 ≥ **0.6**；Hit@K 只展示、不计入总分。
- 人工改判：只对 `SUCCEEDED` 的题、且运行已结束；改判写 `manual_override=1` + `final_pass`，重新计算运行 `final_pass_rate`；`passed=null` 恢复 `final_pass = auto_pass`、`manual_override=0`。前端逐题标「人工改判：通过/未通过」并显示自动原判。

## 五、前端 `/eval`（`web/src/platform/eval/EvalView.vue`）

- 侧栏新增「评」入口（`AgentSwitcher.vue` → `/eval`，路由见 `web/src/app/router/index.ts`）；API 封装 `web/src/shared/api/rag-eval-api.ts`，类型在 `web/src/shared/types/api.types.ts`。管理端 `web-admin` 评测页不动。
- 数据集管理：新建 / 编辑 / 删除数据集（二次确认，级联删除其用例与运行）；左侧列表显示用例数；右侧选中后显示用例表、添加/编辑/删除用例弹窗（问题、参考答案、分类、期望文档多选；候选来自本人知识库最新文档）、裁判模型下拉（qwen-plus 默认 / qwen-max）与「发起评测」。
- 裁判系统提示词可由 Nacos Prompt `prompt.eval.judge.system` 维护（控制台唯一编辑源、读 `latest`，取不到/含占位符回退 `DashScopeLlmJudgeClient.SYSTEM`），详见 [`docs/prompt-nacos-落地.md`](./prompt-nacos-落地.md)。
- 运行记录：最近 50 条（数据集、裁判模型、状态、进度、回答均分、Hit@K / MRR、最终通过率、平均耗时、创建时间）；有进行中运行每 3 秒自动刷新；点「查看详情」进入详情，运行未结束同样每 3 秒轮询。
- 运行详情：12 个汇总卡片（回答均分、四维均分、Hit@K、MRR、自动通过率、最终通过率、平均耗时、总 token、费用估算）；逐题卡片（问题、状态、自动/人工通过标签与改判按钮、失败原因、期望 vs 实际回答、四维分 + 回答分 + 裁判理由、期望文档、Hit/rank/MRR、平均向量/rerank 分、检索次数、耗时、token）；检索详情复用 `RetrievalDetails.vue`。

## 六、测试

- `RagEvalScoringTest`（新，7 个）：综合分有/无期望文档、阈值边界 0.6、跨调用取最佳 rank 的 Hit/MRR、无期望文档为 null、平均分数只算有分数的命中、裁判代码块/越界分数容错、缺维/非 JSON/非数字拒绝、模型名归一化与未知拒绝（含 qwen-turbo 拒绝）、裁判错误体压成一行摘要。
- `RetrievalTraceRecorderTest`（新，3 个）覆盖检索详情事件 round-trip 与租户隔离，评测逐题详情依赖同一链路。
- 全量 `mvn -o test` 通过；前端 `vue-tsc -b`、`vite build`、改动文件 eslint 通过。真实 MySQL 迁移（V53/V54）与真实 DashScope 调用需在运行环境手工验收：登录 → `/kb` 上传文档并等 SUCCESS → `/rag` 提问看默认展开的检索详情与历史回放 → `/eval` 建 2 条含期望文档的用例发起评测看进度/分数/改判。

## 明确不做

- 不做两次运行对比、趋势图、多模型对比、报告导出、评测套件、自动重试/失败题重跑、排序/筛选运行记录。
- 不照搬 dream-saas 的 9 维 EvalRunner 权重、heuristic RAGAS（词重叠四维）、成本约束循环、坏例回流；不做管理端全局评测页。
- 不做评测进程崩溃后的自动恢复或断点续跑；不做 Nacos 可配权重/阈值（固定 0.4/0.6/0.6）。
- 不做评测独立免费额度：按现有用户额度与并发口径计入。

## 后续

- 可加 Nacos 配置项（权重、阈值、仲裁模型白名单、单题超时）与运行取消/重跑失败题。
- 可把运行记录分页、对比报告与评测数据保留策略接入现有任务/清理机制。
