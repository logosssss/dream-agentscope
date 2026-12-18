# agent-platform（基础层）

基础层（`agent-platform`）：只被上层依赖，自身不得依赖 `core` / `products` / `app`。
反向依赖由 `ArchitectureTest` 的四层规则（`PLATFORM_MUST_NOT_DEPEND_ON_UPPER_LAYERS`）守着。

| 模块 | 职责 |
| --- | --- |
| `agent-common` | 异常、DTO、上下文、令牌比较 |
| `agent-readmodel` | 多进程共用表的唯一 owner：entity + Mapper + XML（只放数据形状，不含业务规则） |
| `agent-db` | 全仓 Flyway SQL 唯一来源（无业务 Java；仅用户进程迁移） |
| `agent-vector` | Milvus 集合与检索相关 |
| `agent-object-store` | 对象存储抽象（local / OSS / S3 / MinIO） |
| `agent-cache-api` | 缓存门面、键、限流 / 布隆形状；业务只依赖它 |
| `agent-cache-redis` | 缓存 Redis 实现（Lettuce + Redisson）；仅 bootstrap / admin 装配 |
| `agent-state` | DistributedStore / 远程工作区状态 |
| `agent-semantic` | 语义契约 / api / 共享权限·提示词·目录（不含具体产品实现） |
| `agent-product-api` | 产品契约：`ProductModule`（agentId / 工具 / 完成判据 / 装配） |
| `agent-ops` | 两个进程共用的运营行为：租户/用户目录、额度、待办、附件、删除请求、用量读侧 |
| `agent-test-support` | 测试替身与夹具（`test-jar`，不进部署包） |

## 缓存层

原 `agent-cache` 聚合器已并入本层（两个子模块直接列在 `agent-platform` 下）。
业务只依赖 `agent-cache-api`；Redis 族实现在 `agent-cache-redis`（Lettuce + Redisson）。

- `agent-cache-api`：N3 小接口、`CacheFacade`、`CacheKeys`；含 RateLimiter / Bloom 形状
- `agent-cache-redis`：连接与实现；配置前缀 `agentscope.cache.redis`

依赖方向：

- access / runtime / product → **api**（不碰 redis 实现）
- 仅 `agent-bootstrap` / `agent-admin` 引入 **redis 实现** 做建连与装配
- semantic / state / vector / objectstore 禁止依赖 cache（ArchUnit）

锁定见 [`docs/cache-落地.md`](../docs/cache-落地.md)；拓扑短记见 [`docs/packaging-落地.md`](../docs/packaging-落地.md)「缓存层拓扑」；图册图 2：[`docs/diagrams/architecture.md`](../docs/diagrams/architecture.md)。
