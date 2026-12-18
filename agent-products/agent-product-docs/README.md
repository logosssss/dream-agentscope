# agent-product-docs

文档产品（products）：经 `ProductModule` 把 `agent-core/agent-docs` 的检索与问答接成一个可挂载的 Agent 产品（agentId `docs-v1`）。

- 契约：实现 `com.zhu.product.api.ProductModule`；单篇问答走 `DocsCompleter`，嵌入复用运行层已有的嵌入器
- HTTP：`/api/docs*`（`DocsController`）；定时同步 `DocsSyncScheduler`
- 依赖：`agent-docs`、`agent-runtime`、`agent-semantic`、`agent-common`（不得依赖 `app` 层）
