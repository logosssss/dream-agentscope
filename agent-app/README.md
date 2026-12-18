# agent-app（接入与装配）

接入与装配层（`agent-app`）：两个进程入口（用户进程 `agent-bootstrap`、管理进程 `agent-admin`）与用户侧接入 `agent-access`。
可以依赖 `platform` / `core` / `products`；反向不行。

| 模块 | 职责 |
| --- | --- |
| `agent-access` | 用户侧 HTTP、身份、额度、聊天接入 |
| `agent-admin` | 管理进程入口（租户、额度、模型、审计等运维 API） |
| `agent-bootstrap` | 用户进程入口，聚合扫描 `com.zhu` |
