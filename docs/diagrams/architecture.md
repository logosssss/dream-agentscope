# 架构图（1～3）

结论权威：现码 / 根 [`README.md`](../../README.md) / 各落地文。索引见 [README.md](./README.md)。  
多产品锁定见 [`docs/packaging-落地.md`](../packaging-落地.md)「多产品拓扑」与 [`agent-products/README.md`](../../agent-products/README.md)。  
缓存层锁定见 [`docs/cache-落地.md`](../cache-落地.md) 与 [`docs/packaging-落地.md`](../packaging-落地.md)「缓存层拓扑」。

## 1. 部署拓扑

双进程、双前端与中间件关系。用户进程执行 Flyway 与对话；管理进程不跑对话。

```mermaid
flowchart LR
  Browser["浏览器"]
  Web["web :5173"]
  WebAdmin["web-admin :5174"]
  Nginx["Nginx 可选\n代填 X-Caller-Token"]
    User["用户进程\nagent-bootstrap :8093（应用，写死配置）/ 指标 127.0.0.1:8094"]
  Admin["管理进程\nagent-admin :8100"]
  MySQL[(MySQL)]
  Redis[(Redis)]
  Milvus[(Milvus)]
  Nacos[(Nacos\nAGENT_PLATFORM)]
  Model["模型服务\n如 DashScope"]

  Browser --> Web
  Browser --> WebAdmin
  Browser --> Nginx
  Web --> User
  WebAdmin --> Admin
  Nginx --> User
  User --> MySQL
  User --> Redis
  User --> Milvus
  User --> Nacos
  User --> Model
  Admin --> MySQL
  Admin --> Redis
  Admin --> Milvus
  Admin --> Nacos
```

要点：两进程启动均须连上 MySQL / Redis / Milvus；配了 `NACOS_ADDR` 须拉到 infra + 业务两份配置。

## 2. 模块依赖方向

Maven 模块与 ArchUnit 禁向（可执行规则在 `ArchitectureTest`）。箭头表示「允许依赖」。

```mermaid
flowchart TB
  bootstrap["agent-bootstrap"]
  products["products/*\n如 companion"]
  admin["agent-admin"]
  access["agent-access"]
  runtime["agent-runtime"]
  semantic["agent-semantic\n契约/api/共享存储"]
  productApi["agent-product-api\nProductModule 契约"]
  readmodel["agent-readmodel\n共享表 entity/Mapper/XML"]
  db["agent-db\nFlyway SQL"]
  state["agent-state"]
  vector["agent-vector"]
  objectstore["agent-object-store"]
  cacheApi["agent-cache-api"]
  cacheRedis["agent-cache-redis\nLettuce+Redisson"]
  common["agent-common"]

  bootstrap --> access
  bootstrap --> runtime
  bootstrap --> semantic
  bootstrap --> productApi
  bootstrap --> readmodel
  bootstrap --> products
  bootstrap --> db
  bootstrap --> state
  bootstrap --> vector
  bootstrap --> cacheRedis
  products --> runtime
  products --> productApi
  products --> semantic
  products --> cacheApi
  products --> common
  admin --> cacheRedis
  admin --> readmodel
  admin --> common
  access --> runtime
  access --> readmodel
  access --> semantic
  access --> cacheApi
  access --> common
  runtime --> semantic
  runtime --> productApi
  runtime --> readmodel
  runtime --> state
  runtime --> vector
  runtime --> cacheApi
  runtime --> common
  cacheRedis --> cacheApi
  cacheApi --> common
  semantic --> common
  state --> common
  state --> objectstore
  vector --> common
  objectstore --> common
```

ArchUnit 要点（禁止）：

- `semantic` ↛ `runtime` / `access` / `com.zhu.product..` / `cache`
- `runtime` ↛ `semantic.application` / `semantic.infrastructure`（只碰 contract）；`runtime` 只许看 `com.zhu.product.api..`（具体产品实现不可见）；`runtime` ↛ `cache.redis`
- `agent-readmodel` ↛ access / admin / runtime / product / state / vector / objectstore / cache / AgentScope；其中不得出现 `@Service` / `@Component` / `@Transactional`
- `com.zhu.product..` ↛ `access`；`com.zhu.product..` ↛ `cache.redis`
- `access` / `runtime` / `product` ↛ `cache.redis`（只碰 api；实现由启动装配引入）
- `state` / `vector` / `objectstore` ↛ 业务包与 `cache`（细则见测试）
- `access` ↛ `io.agentscope..`；`access` ↛ `runtime.infrastructure`
- `access.api.controller` ↛ `infrastructure.persistence`

二期短记：Wx `access_token`、audit ACTIVE/额度读穿见 [`docs/cache-落地.md`](../cache-落地.md)；`RateLimiter`/`BloomFilter` 已挂门面、未接业务。

## 3. 管理进程边界

管理进程不依赖运行层、接入层、Harness、产品模块；不执行 Flyway；不跑对话模型链路。  
用户进程（P3/A1）：**单 JVM**；`bootstrap` 唯一用户 App；classpath 挂 `agent-product-*`；Gateway 按 `ProductModuleRegistry` 挂长驻 Agent（echo 仍平台挂）。

```mermaid
flowchart TB
  subgraph userProc ["用户进程 agent-bootstrap"]
    accessU["agent-access"]
    runtimeU["agent-runtime + Harness"]
    productU["agent-product-*\nBinding / 人格 / 工具"]
    flyway["Flyway"]
    chat["对话 / SSE / PendingAsk"]
  end
  subgraph adminProc ["管理进程 agent-admin"]
    adminApi["租户 / 额度 / 工具权限 / 审计查询"]
    noRuntime["不依赖 runtime / access / Harness / product"]
  end
  MySQL[(MySQL)]
  Redis[(Redis)]
  Milvus[(Milvus)]

  accessU --> runtimeU
  productU --> runtimeU
  runtimeU --> chat
  flyway --> MySQL
  userProc --> MySQL
  userProc --> Redis
  userProc --> Milvus
  adminProc --> MySQL
  adminProc --> Redis
  adminProc --> Milvus
  adminApi -.->|禁止| runtimeU
```
