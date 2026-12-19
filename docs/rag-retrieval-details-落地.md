# RAG 检索详情（实时 SSE + 分数 + 历史回放）落地

状态：**已完成**（2026-12-19）

> 背景：`/rag` 回答只能看到正文，看不到某轮是否检索、查了什么、命中哪些切块、向量/重排分数是多少。
> 本次在回答级展示「检索详情」：`knowledge_search` 每次执行完立即推送，默认展开；历史会话按 `runId` 回放。

## 一、分数与命中路径

- `runtime.domain.knowledge.RerankedChunk(KnowledgeChunkItem chunk, Double score)`；`ChunkReranker` 新增默认方法 `rerankScored(query, candidates, topK)`，旧 `rerank` 行为不变（未覆盖的实现分数为 null）。
- `DashScopeChunkReranker` 覆盖 `rerankScored`：从百炼 rerank 响应的 `output.results[]` 同时解析 `index` 与 `relevance_score`；HTTP 非 2xx / 解析失败 / 无密钥 / 空白查询仍退回原序截断，分数为 null。旧 `parseIndices` / `mapByIndex` 保留并委托新解析。
- `KnowledgeSearchTool`：
  - 向量路的 `VectorHit.score` 按切块 id 保留为 `vectorScore`；全文路命中的 id 集合参与路径判定。
  - 每条最终命中记录：`rank`（1 起）、`chunkId`、`kbId`、`docId`、`version`、`titleHint`、`chunkIndex`、`content`（切块原文）、`paths`（`vector` / `fulltext`，可同时有）、`vectorScore`、`rerankScore`。
  - 每次调用记录：`runId`、`sessionId`、`agentId`、`callNo`（本轮内从 1 递增）、`query`、`degraded`（向量路不可用/失败降级全文）、`elapsedMs`、`hits`（可为空，未命中也保留这次调用）。

## 二、实时推送链路

- `AgentStreamEvent` 新增常量 `KNOWLEDGE_RETRIEVAL = "knowledge_retrieval"`，其 `text` 是 `KnowledgeRetrievalDetail` 的 JSON；原有事件类型与语义不变。
- `TurnSignals` 新增本轮检索事件通道（Reactor `Sinks.Many`，上限缓冲）与调用序号：
  - `knowledge_search` 通过 `RuntimeContext.get(TurnSignals.class)` 发布事件；没有共享信号时不发事件（同步普通返回仍正常）。
  - `ChannelGateway` 的 WEB / API 流式 `watch(...)` 把主事件流与该通道 `Flux.merge`；主事件流完成/失败/取消时在 `doFinally` 里收口检索通道，避免合并流挂住。
- SSE 透传：`ChatSse` 按事件 `type` 生成帧，自动包含 `knowledge_retrieval`；`ChatController.stream` 捕获请求线程的 `tenantId / userId`，用 `RetrievalTraceRecorder.capture(...)` 侧听并把检索事件落库，其它事件原样通过。

## 三、持久化与回读

- 迁移 `V53__kb_retrieval_trace.sql`：`kb_retrieval_trace`（`run_id / session_id / tenant_id / user_id / agent_id / call_no / query_text / degraded / elapsed_ms / hit_count / hits_json / created_at`；`idx_run`、`idx_owner_session`）。
- 接入层：`RetrievalTraceRecorder`（记录/回读/删除）、`RetrievalTraceStore` + `MysqlRetrievalTraceStore`（MyBatis-Plus `KbRetrievalTraceMapper`，查询恒带 `tenant_id + user_id + session_id`）/ `AbsentRetrievalTraceStore`（MySQL 关闭时空实现）。
- 回读接口：`GET /api/kb/retrievals?sessionId=...`（`RetrievalTraceController`，需登录；按 `created_at, call_no` 返回本人本租户该会话的全部 `KnowledgeRetrievalDetail`，每条带 `runId` 供前端挂回对应回答）。
- 数据删除：`UserDataPurger` 在 SESSION 删除时按 `session_id`(+tenant) 删除，在 ALL 删除时按租户/用户删除 `kb_retrieval_trace`；评测在 ALL 删除时一并删除 `rag_eval_*`。

## 四、前端

- `useStreaming`：`STREAM_EVENT.RETRIEVAL = 'knowledge_retrieval'`；解析 JSON 交给 `StreamHandlers.onRetrieval`（解析失败只丢展示，不影响正文）。
- `useChatStore.ChatMessage` 新增可选 `retrievals?: KnowledgeRetrievalDetail[]`；`ChatContainer` 在发送时把实时事件追加到当前助手消息，并在助手气泡下方渲染，保持正文继续流式生成。
- 新组件 `web/src/platform/chat-core/components/RetrievalDetails.vue`（默认展开，无折叠）：每次调用一块（查询词、耗时、命中数、降级提示），命中按 rank 列出标题、docId / 版本 / 块序号、路径（向量/全文/两者）、`向量相似度`、`rerank` 分数（三位小数，缺省 `—`）与切块原文。
- 历史回放：`RagView.loadHistory` 拉消息后调用 `getSessionRetrievals(sessionId)`，按 `runId` 分组挂到助手消息上；详情拉取失败不挡历史消息。其它 Agent 页面不接线，因此不展示检索卡片。

## 五、测试

- `DashScopeChunkRerankerTest` 新增 `parseScoresKeepsRelevanceScoreAndMapsInOrder`。
- `KnowledgeSearchToolTest` 新增 `emitsRetrievalDetailWithScoresAndPaths`、`emitsDegradedRetrievalDetailWhenVectorFails`。
- `RetrievalTraceRecorderTest`（新）：事件 JSON round-trip 落库/回读、所有者/租户/会话隔离、`capture` 透传非检索事件、坏 JSON 与缺身份跳过。
- 全量 `mvn -o test` 通过；前端 `vue-tsc -b`、`vite build`、改动文件 eslint 通过。

## 明确不做

- 不做管理端 RAG 观测 / 检索调试台，不改检索算法（Hybrid 合并、topK=5、rerank 模型均不变），不做回答正文里的引用角标。
- 不展示原始向量，只展示向量相似度与 rerank 分数。
- 不为同步 `/api/chat` 落检索详情（`/rag` 走 SSE，评测执行器自行采集）；API 流式虽然会转发事件，但 web 端没有页面展示。
- 删除单文档 / 单库不追溯改写历史检索详情里已保存的切块摘录；用户数据删除（ALL）会清理整表记录。
- 不做检索详情的分页、导出或保留策略。

## 后续

- 如需控制 `kb_retrieval_trace` 增长，可加保留天数任务或随会话清理策略一并接入。
