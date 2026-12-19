# 文档索引

仓库里文档分四层：**工程调整记录**（按 P0–P16 顺序做过的结构性改动）、**能力落地记录**（每个功能块一份，含「明确不做」）、**手册 / 图册 / 教程**（面向人读）、**参考长文**（含历史草案，冲突时听现码）。

约定：每份 `*-落地.md` 都在标题下写 `状态：**已完成**`；相对链接由 `agent-bootstrap` 的 `DocsLinkTest` 在 CI 里守着，改名或搬家时不会悄悄烂掉。

## 工程调整（P0 → P16）

| 文档 | 一句话 |
| --- | --- |
| [P0 构建护栏与前端工程化](./engineering-p0-guardrails-落地.md) | mvnw、enforcer、surefire 固定 `-Duser.home`、CI 三段、前端网关令牌与 lint/test |
| [P1 `agent-readmodel` 抽取](./engineering-p1-readmodel-落地.md) | 15 张跨进程共用表的 entity / Mapper / XML 收成一个只读模块 |
| [P2 `ProductModule` 契约合并](./engineering-p2-product-module-落地.md) | `agent-product-api`：一个产品只实现一次装配与语义 |
| [P3 闸门顺序与可测单元](./engineering-p3-testing-落地.md) | `GateChain` + 五个窄端口 + `agent-test-support` 替身 |
| [P4 配置语义校验与文档导航](./engineering-p4-config-docs-落地.md) | `AgentRuntimeProperties.validate()` 拒收语义非法推送；本索引与链接检查 |
| [P5 端到端测试](./engineering-p5-e2e-落地.md) | Testcontainers 起真 MySQL + Redis：Flyway → 注册 → 登录 → 附件落库 |
| [P6 数据生命周期](./engineering-p6-data-lifecycle-落地.md) | 删除请求批准后真删（含字节与向量）、审计脱敏、保留策略真清理 |
| [P7 `agent-ops` 抽取](./engineering-p7-ops-落地.md) | access/admin 的 45 个同名运营类收成一份，两进程只留一个定义 |
| [P8 对话链路端到端](./engineering-p8-chat-e2e-落地.md) | `POST /api/chat` 一整轮：只替身执行缝，运行记录与气泡真落库 |
| [P9 调度真消费](./engineering-p9-schedule-落地.md) | `agent_task_schedule` 到期自动触发：算下次触发、抢推进、发布任务、写回结果 |
| [P10 任务真实 handler](./engineering-p10-task-handlers-落地.md) | BACKFILL / REPORT / BATCH 有真实行为；分发器改按 AgentTaskExecutor 找实现 |
| [P11 对话多轮与失败](./engineering-p11-chat-multiturn-落地.md) | 同会话第二轮（seq/标题/轮数）与执行失败（FAILED、零气泡、额度不返还）的端到端 |
| [P12 安全响应头与 CSP](./engineering-p12-security-headers-落地.md) | 接口四个安全头 + `no-store`；页面 CSP/HSTS 落 Nginx 示例 |
| [P13 请求号串联](./engineering-p13-request-id-落地.md) | `X-Request-Id` 落进 `agent_run.request_id` 并回显，可按号回查一轮 |
| [P14 审计归属](./engineering-p14-audit-run-id-落地.md) | 运行号在调用前固定，`agent_event_audit` 带上 `run_id` / `session_id` |
| [P15 审计查询](./engineering-p15-audit-query-落地.md) | 按运行号 / 会话 / 操作者回查审计，管理端「执行事件」页签 |
| [P16 运行详情](./engineering-p16-run-detail-落地.md) | `agent_run` / `agent_run_step` 归 readmodel；管理端可按请求号/会话查运行、看步骤与同一轮审计 |
| [工程 / 模块评估](./engineering-module-review.md) | P0 之前的模块与测试现状评估（决策用，已被 P0–P4 部分推翻） |
| [AgentScope 落地评估](./agentscope-landing-review.md) | 与参考长文的漂移对照 |

## 能力落地

| 文档 | 一句话 |
| --- | --- |
| [Channel Gateway](./channel-gateway-落地.md) | 一条进程内网关按 channel 分发到 main Agent |
| [API Channel](./api-channel-落地.md) | API 通道可指定 agentId，且必须已注册 |
| [Cache](./cache-落地.md) | `agent-cache-api` 端口 + Redis 实现，业务不碰 Redisson |
| [Audit 拆分](./audit-split-落地.md) | 撤销 `agent-audit`，写入回落各模块 |
| [Packaging](./packaging-落地.md) | 12→14 模块的分包口径与依赖方向 |
| [RAG Agent](./rag-agent-落地.md) | 第二个对话 Agent `rag-v1`：只挂 `knowledge_search`、独立入口 `/rag`、会话按 Agent 隔离 |
| [知识库多格式上传](./knowledge-multiformat-落地.md) | PDF/DOCX/XLSX/PPTX/HTML + 文本抽取；上限全由 Nacos 配置，`/api/kb/limits` 驱动前端 |
| [知识库文档管理增强](./kb-document-management-落地.md) | `/kb` 知识库重命名、文档正文读取、查看/编辑新版本/搜索/状态筛选/分页 |
| [RAG 检索详情](./rag-retrieval-details-落地.md) | `/rag` 回答级检索详情：向量相似度 + rerank 分数、实时 SSE、历史回放（`kb_retrieval_trace`） |
| [用户端 RAG 评测](./rag-eval-落地.md) | `/eval` 数据集/用例、后台逐题评测、LLM Judge 四维、Hit@K/MRR、人工改判（`rag_eval_*`） |
| [提示词接入 Nacos Prompt 管理](./prompt-nacos-落地.md) | 4 条提示词由 Nacos 控制台唯一维护（latest 热更新、代码兜底）；管理端只读「Prompt 状态」；下线仓库发布工具 |
| [Nacos Agent 管理目录登记](./nacos-agent-registry-落地.md) | 控制台手工发布 `dream-companion` / `dream-rag` 的 A2A AgentCard 与声明地址；本期不注册运行端点，附二期 A2A 路线 |
| [Nacos Skill 管理目录登记](./nacos-skill-registry-落地.md) | `dream-saas-guide` 平台使用指南 Skill（1.0.0）上传发布到 Nacos Skill 管理（PUBLIC）；仓库留源稿/ZIP，不接 Agent 运行时 |
| [Nacos Skill 接入 Agent 运行时](./nacos-skill-runtime-落地.md) | companion / RAG 挂载 Nacos 只读 Skill 仓库：允许清单、60s TTL 懒刷新、失败保留上次成功、明确缺失移除；动态 Skill 继续关闭 |
| [Nacos MCP 管理自动发现接入 companion](./nacos-mcp-discovery-落地.md) | companion 只读 Nacos MCP 管理（允许清单、60s TTL、失败降级、手写 servers 保留且优先）；只自动接远程 http/sse，RAG 不挂 |
| [百炼第三方模型接入（provider bailian）](./bailian-model-provider-落地.md) | 新增 `bailian:模型名` provider，走百炼 OpenAI 兼容模式，支持 glm-5.4 / kimi-k3.1-pro / deepseek-v4.1-flash-* / qwen4-35b-a3b 等；原 `dashscope:` 仍服务 Qwen 原生模型 |
| [菜谱 MCP（howtocook）接入 companion](./howtocook-mcp-落地.md) | 搭子生活服务补“今天吃什么/菜谱推荐”：本地 127.0.0.1:18080 常驻 howtocook-mcp HTTP（只回环），Nacos MCP 自动发现 + 5 个工具 + 忌口/过敏记忆规则；现网部署步骤待执行 |
| [Permission Gate](./permission-gate-落地.md) | 工具级放行 / 询问 / 拒绝 |
| [Permission Engine](./permission-engine-落地.md) | 规则编译与热更校验 |
| [Compaction](./compaction-落地.md) | 上下文压缩接入 |
| [Compaction Hook](./compaction-hook-落地.md) | 紧急溢出的窄范围兜底 |
| [Tool Result Eviction](./tool-result-eviction-落地.md) | 工具结果淘汰 |
| [Memory 长期](./memory-longterm-落地.md) | 情景记忆迁入 Harness |
| [Memory 硬删](./memory-hard-delete-落地.md) | 情景记忆与画像表下线 |
| [审批硬删](./approval-hard-delete-落地.md) | 审批表下线，改由进程内 `PendingAskFacade` 驱动 |
| [Subagent](./subagent-落地.md) | 本地子 Agent |
| [Remote Subagent](./remote-subagent-落地.md) | 远程子 Agent（学习窄专题） |
| [Skills](./skills-落地.md) | 技能装载 |
| [Skills Curator](./skills-curator-落地.md) | 技能策展 / manage |
| [MCP](./mcp-落地.md) | MCP 工具接入 |
| [Sandbox](./sandbox-落地.md) | Docker 沙箱接线（窄范围） |
| [Wakeup](./wakeup-落地.md) | 进程内 Bus + Dispatcher |
| [Bootstrap 测下沉](./bootstrap-test-sink-落地.md) | 测试从 bootstrap 往所属模块下沉的试点 |
| [README 拆条 D1](./readme-debt-d1-落地.md) | 「还没有」清单拆条 |
| [图册整理](./diagrams-落地.md) | 图册从散落到 `docs/diagrams/` |
| [文档站](./docs-site-落地.md) | 用户进程 `/docs`：公开阅读、搜索，登录后单篇提问 |
| [产品提示词外部化](./prompt-source-落地.md) | 长驻 Agent 的系统提示词装配时读 Nacos，取不到用产品兜底 |
| [时间口径 UTC](./time-utc-落地.md) | 唯一时钟入口 `UtcTimes`；DATETIME 一律 UTC；cron 按显式时区解释 |
| [指标](./metrics-落地.md) | actuator + Prometheus，回环独立端口；模型耗时/token 与一轮对话的结局 |
| [SSE 收口](./sse-lifecycle-落地.md) | 工具步骤记 STARTED、取消兜底摘要、错误回 error 事件、对外事件名脱框架枚举 |

## 门禁

| 文档 | 一句话 |
| --- | --- |
| [开源前门禁清单](./release-gate.md) | 自动化 / 冒烟 / 敏感面三段检查 |
| [门禁复验 R1](./release-gate-r1-落地.md) | 2026-11-17 的复验记录 |

## 手册 / 图册 / 教程

| 入口 | 内容 |
| --- | --- |
| [handbook](./handbook/README.md) | 五篇上手手册：仓库地图、中间件与种子、用户主链路、运行层专题、管理端与前端部署 |
| [diagrams](./diagrams/README.md) | 架构、链路、扩展、流程四张图 |
| [tutorial](./tutorial/README.md) | 面向读者的系列长文（含配图与公众号/Html 版本） |
| [reuse-minimal-agent](./reuse-minimal-agent.md) | 只借 AgentScope 框架能力的最小落法（D+A）与可运行示例 |

## 参考长文（含历史草案）

| 文档 | 用法 |
| --- | --- |
| [AgentScope Java 2.0.4 产品级架构与工程落地指南](./reference/agentscope-architecture-guide.md) | 设计长文；与现码冲突时以 `docs/*-落地.md` 与 README 为准 |
| [企业级多 Agent 平台前端工程开发方案](./reference/frontend-engineering-plan.md) | 前端方案参考 |
| [产品级 RAG 功能落地文档](./reference/product-rag-landing.md) | RAG 能力参考 |

## 怎么加文档

1. 新的能力块写 `*-落地.md`，标题下写 `状态：`，结尾写「明确不做」与「后续」。
2. 在本文加一行链接（分组里挑一个）。
3. 跑 `./mvnw -pl :agent-bootstrap -am -Dtest=DocsLinkTest test`，链接断了当场失败。
