# ① 仓库与双进程地图

## 学习目标

建立「两个进程、平台模块 + 产品聚合、两个前端」的心智模型；知道边界从哪读、架构长文何时翻。

## 必读链接（有序）

1. [根 README — 项目是什么 / 不是什么](../../README.md#项目是什么--不是什么)  
2. [根 README — 架构鸟瞰](../../README.md#架构鸟瞰)（入口；图在图册）  
3. [`docs/diagrams/architecture.md`](../diagrams/architecture.md) — 部署拓扑、模块依赖、管理进程边界（图 1～3）  
4. [根 README — 目录与二次开发入口](../../README.md)（全文扫一遍导航即可）  
5. 模块 README 包表（先扫标题与「还没有」，不深挖实现）：  
   - [`agent-bootstrap`](../../agent-app/agent-bootstrap/README.md)  
   - [`agent-db`](../../agent-platform/agent-db/README.md)  
   - [`agent-access`](../../agent-app/agent-access/README.md)  
   - [`agent-runtime`](../../agent-core/agent-runtime/README.md)  
   - [`agent-semantic`](../../agent-platform/agent-semantic/README.md)  
   - [`agent-products`](../../agent-products/README.md)（当前 companion）  
   - [`agent-common`](../../agent-platform/agent-common/README.md)  
   - [`agent-state`](../../agent-platform/agent-state/README.md)  
   - [`agent-vector`](../../agent-platform/agent-vector/README.md)  
   - [`agent-object-store`](../../agent-platform/agent-object-store/README.md)  
  - [`agent-cache-api`](../../agent-platform/agent-cache-api/README.md)  
  - [`agent-cache-redis`](../../agent-platform/agent-cache-redis/README.md)
  - [`agent-admin`](../../agent-app/agent-admin/README.md)  
6. 前端入口：[web/README](../../web/README.md)、[web-admin/README](../../web-admin/README.md)  
7. （可选加深）[`docs/reference/agentscope-architecture-guide.md`](../../docs/reference/agentscope-architecture-guide.md) — 按需翻，不作从 0 唯一入口；含历史草案  
8. （可选）[`docs/agentscope-landing-review.md`](../agentscope-landing-review.md) — 指南↔现码漂移与「要不要调框架/工程」  
9. （可选）[`docs/packaging-落地.md`](../packaging-落地.md) — 分包边界；正式问题放在 ④ 首节  

## 要搞清的问题

1. 用户进程与管理进程默认端口各是什么？管理进程为什么不跑对话？  
2. 身份在用户侧靠什么？管理侧靠什么？二者令牌能否混用？  
3. 「还没有」以哪里为准？根 README 与模块 README 冲突时听谁的？  
4. 架构指南与当前代码不一致时，以什么为准？（答：现码 + 根 README + `docs/*-落地.md`；长文冲突见 landing-review 漂移表）  
5. `docs/tutorial` 和本 handbook 各服务什么读者？  

## 检查点

- 能用自己的话画出：浏览器 → 用户进程 / 管理进程 → Redis·MySQL·Milvus（及可选 Nacos）的关系。  
- 不要求本机已启动进程（启动在 ②③）。  
