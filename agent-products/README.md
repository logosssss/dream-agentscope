# agent-products（产品实现）

产品实现层（`agent-products`）：各 `agent-product-*` 的 `parent` 指向本 POM，坐标与插件版本仍由根 `dream-agentscope` 管理。不得依赖 `app` 层（`ArchitectureTest` 的 `PRODUCTS_MUST_NOT_DEPEND_ON_APP` 守着）。

## 拓扑（已锁定：P3 / A1）

| 项 | 约定 |
| --- | --- |
| 进程 | **单用户进程**：仍只跑 `agent-bootstrap`；管理进程不依赖本聚合 |
| classpath | bootstrap 依赖需要的 `agent-product-*`；Spring 扫 `com.zhu` 挂 `ProductModule` |
| 挂载 | Gateway 经 `ProductModuleRegistry` 按 `agentId` 挂长驻 Agent（契约在 `agent-product-api`）；**echo 仍平台**（E1） |
| semantic | 只留契约 / `api` / 共享权限·提示词·目录（S1）；产品实现不回灌 |
| 分包 | 根包只放 `package-info`；域包如 `persona` / `semantic` / `tool` / `binding` |

当前子模块：

- `agent-product-companion` — 搭子（`persona` / `semantic` / `tool` / `binding`）
- `agent-product-docs` — 文档站单篇问答（`docs-v1`，非 main，无工具）
- `agent-product-rag` — 知识库问答（`rag-v1`，非 main，只挂 `knowledge_search`；见 [`docs/rag-agent-落地.md`](../docs/rag-agent-落地.md)）

新产品模块沿用同一分包与依赖方向；是否做 main 由 `mainAgent()` 决定，但全集恰好一个 main。

## 边界（ArchUnit，见 `ArchitectureTest`）

- `runtime` 只能看 `com.zhu.product.api..`（经 `ProductModule` 契约挂入，看不到具体产品实现）
- `com.zhu.product..` ↛ `access`
- `semantic` ↛ `com.zhu.product..`（勿与 `contract.product` 包名混淆）

图：[`docs/diagrams/architecture.md`](../docs/diagrams/architecture.md)（图 2～3）。锁定摘要：[`docs/packaging-落地.md`](../docs/packaging-落地.md)#多产品拓扑。
