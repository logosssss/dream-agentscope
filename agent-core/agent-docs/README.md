# agent-docs

文档域（core）：把仓库 `docs/` 同步成可检索的知识，并提供公开文档站的阅读、搜索与单篇提问。

- 依赖：`agent-vector`、`agent-common`（见 `pom.xml`）
- 入口：`/docs`（用户进程 `agent-app/agent-bootstrap` 装配；HTTP 与控制面在 `agent-app/agent-access`）
- 记录：[`docs-site-落地.md`](../../docs/docs-site-落地.md)
