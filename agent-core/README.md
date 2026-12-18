# agent-core（核心层）

核心层（`agent-core`）：只能依赖 `platform`，不得依赖 `products` / `app`。
反向依赖由 `ArchitectureTest` 的 `CORE_MUST_NOT_DEPEND_ON_PRODUCTS_OR_APP` 守着。

| 模块 | 职责 |
| --- | --- |
| `agent-runtime` | 执行内核：HarnessAgent、中间件、产品缝（`ProductModule`）、工具挂载 |
| `agent-docs` | 文档域：公开阅读、搜索、单篇提问、入库 |
