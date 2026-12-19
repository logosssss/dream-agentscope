# agent-admin

管理进程。给运维看进程状态，不参与对话。和用户进程分开启动，端口 `8100`。

坐标：`com.zhu:agent-admin`。包名：`com.zhu.admin`。

## 包

门面按资源域分包，与 `docs/packaging-落地.md` 对齐。URL 与类名前缀不变。

| 包 | 作用 |
| --- | --- |
| `api.controller.event` / `api.dto.event` | 事件审计查询、后台操作审计 |
| `api.controller.billing` / `api.dto.billing` | 账单与模型单价 |
| `api.controller.model` / `api.dto.model` | 模型配置 |
| `api.controller.quota` / `api.dto.quota` | 租户额度与用量流水 |
| `api.controller.tenant` / `api.dto.tenant` | 租户与租户用户 |
| `api.controller.deletion` / `api.dto.deletion` | 删除请求决定 |
| `api.controller.eval` / `api.dto.eval` | 评测集、用例与跑次 |
| `api.controller.retention` / `api.dto.retention` | 数据保留策略 |
| `api.controller.schedule` / `api.dto.schedule` | 任务调度登记（算下次触发；触发在用户进程） |
| `api.controller.safety` | 安全干预目录 |
| `api.controller.tool` / `api.dto.tool` | 工具目录与权限登记 |
| `api.controller.health` / `api.dto.health` | 存活、就绪与 info |
| `api.controller.support` | 异常处理与操作审计 Advice |
| `application` | 就绪探测与操作审计挂钩（本块未拆） |

## 依赖

依赖 `agent-common`、`agent-readmodel`、`agent-cache-api`、`agent-semantic`、Web、MyBatis-Plus、`agent-cache-redis`、`nacos-client` 和 `mysql-connector-j`。审计/租户/额度等管理目录在本模块实现，但**共用表的 entity 与 Mapper 在 `agent-readmodel`**，不在这里再写一份；工具目录登记走语义模块。不依赖 `agent-runtime`、`agent-access`、`agent-state`，也不依赖 Harness。Redis 建连由 `agent-cache-redis` 自动配置，本进程只做启动/就绪探测。
`NACOS_ADDR` 有值时启动必须拉到 `agent-admin-infra.yaml`（连接/密钥，不热更）与 `agent-admin.yaml`（业务白名单可空，正文非空即可），group `AGENT_PLATFORM`，缺一退出。地址为空不连，连接可读环境变量。不做业务热更监听、服务发现。管理进程不装配 MCP（MCP 仅用户进程 companion，见 `docs/mcp-落地.md`）。

`agent-bootstrap` 不依赖本模块。用户进程扫描 `com.zhu` 时，classpath 上没有这些类，管理接口不会混进对话进程。

## 启动

在仓库根、使用 JDK 21：

```text
mvn -pl :agent-admin -am spring-boot:run
```

`src/main/resources/application.yml` 把端口固定为 `8100`。本进程排除 Flyway，不改表。MySQL、Redis、Milvus 没配或连不上就退出。连接池最大 20、最小空闲 5，和用户进程加在一起要算进 MySQL `max_connections`。停机时先不再接新 HTTP，最多再等 30 秒。

## 接口

| 路径 | 作用 |
| --- | --- |
| `GET /health/live` | 只表示管理进程还在，不查用户进程、数据库或模型 |
| `GET /health/ready` | 探测 MySQL、Redis、Milvus。任一项失败 HTTP 503。测试里三项为 SKIPPED |
| `GET /api/admin/info` | 角色为 `admin` |
| `GET /api/admin/audits` | 审计事件，可按 `runId` / `sessionId` / `userId` 过滤；默认 50 条，最多 100 条 |
| `GET /api/admin/runs` | 运行记录，可按 `userId` / `sessionId` / `status` 过滤；默认 50 条，最多 100 条。只读 |
| `GET /api/admin/runs/{runId}` | 一轮运行的详情与步骤；找不到回 404。只读 |
| `POST /api/admin/billing/drafts` | 按租户和区间生成一张草稿账单。MySQL 关闭时返回不可用 |
| `POST /api/admin/billing/confirmations` | 把对应草稿改成已确认，不重算金额。没有账单时返回找不到 |
| `POST /api/admin/billing/invoices` | 把已确认的账单改成已开票，不重算金额。草稿要先确认 |
| `POST /api/admin/billing/payments` | 把已开票的账单改成已付款，不重算金额。还没开票的不能付 |
| `GET /api/admin/tenants` | 最近登记的租户，默认 50 条，最多 100 条。含停用和关闭。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenants` | 登记一个可用租户，套餐固定 `standard`。不建用户。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenants/{tenantId}/suspend` | 把可用租户改成 `SUSPENDED`。不删数据，也不关账号。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenants/{tenantId}/close` | 把尚未关闭的租户改成 `CLOSED`。不删数据。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenants/{tenantId}/restore` | 把停用或关闭的租户改回 `ACTIVE`。不改用户状态。MySQL 关闭时返回不可用 |
| `GET /api/admin/tenant-users` | 某个租户最近登记的用户，默认 50 条，最多 100 条。含停用。必须带租户。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-users` | 给已登记租户挂一个可用用户。不写角色，也不登录。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-users/{tenantId}/{userId}/disable` | 把可用用户改成 `DISABLED`。不删数据。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-users/{tenantId}/{userId}/restore` | 把停用用户改回 `ACTIVE`。不写角色。MySQL 关闭时返回不可用 |
| `GET /api/admin/tenant-quotas` | 最近登记的每日请求上限，默认 50 条，最多 100 条。不带回已用量。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-quotas` | 登记每日请求上限，类型固定 `REQUESTS`，周期固定 `DAILY`。不改已有行。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-quotas/{tenantId}` | 改已有的每日请求上限。没有这一行返回找不到。不重置已用量。MySQL 关闭时返回不可用 |
| `GET /api/admin/tenant-token-quotas` | 最近登记的每日 token 上限，默认 50 条，最多 100 条。不带回已用量。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-token-quotas` | 登记每日 token 上限，类型固定 `TOKENS`，周期固定 `DAILY`。不改已有行。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-token-quotas/{tenantId}` | 改已有的每日 token 上限。没有这一行返回找不到。不重置已用量。MySQL 关闭时返回不可用 |
| `GET /api/admin/tenant-cost-quotas` | 最近登记的每日费用上限（微单位），默认 50 条，最多 100 条。不带回已用量。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-cost-quotas` | 登记每日费用上限，类型固定 `COST`，周期固定 `DAILY`，`limit` 为金额×1e6。不改已有行。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-cost-quotas/{tenantId}` | 改已有的每日费用上限。没有这一行返回找不到。不重置已用量。MySQL 关闭时返回不可用 |
| `GET /api/admin/tenant-concurrent-quotas` | 最近登记的同时运行上限，默认 50 条，最多 100 条。不带回当前占位。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-concurrent-quotas` | 登记同时运行上限，类型固定 `CONCURRENT_RUNS`，周期固定 `CURRENT`。不改已有行。MySQL 关闭时返回不可用 |
| `POST /api/admin/tenant-concurrent-quotas/{tenantId}` | 改已有的同时运行上限。没有这一行返回找不到。不重置 Redis 占位。MySQL 关闭时返回不可用 |
| `GET /api/admin/quota-usage` | 某个租户最近的每日请求流水，默认 50 条，最多 100 条。不回补。MySQL 关闭时返回不可用 |
| `GET /api/admin/model-prices` | 最近的模型价格，默认 50 条，最多 100 条。MySQL 关闭时返回不可用 |
| `POST /api/admin/model-prices` | 再插入一行价格。不改旧行。取价时用生效开始最晚且仍有效的一行 |
| `GET /api/admin/model-configs` | 最近登记的模型配置，默认 50 条，最多 100 条。含停用。不解析参数。MySQL 关闭时返回不可用 |
| `POST /api/admin/model-configs` | 登记一条模型配置，版本固定 `1.0.0`。用户进程对话会选用启用行。不解析参数。MySQL 关闭时返回不可用 |
| `POST /api/admin/model-configs/{configId}/disable` | 停用仍启用的 `1.0.0`。对话不再选用。MySQL 关闭时返回不可用 |
| `POST /api/admin/model-configs/{configId}/restore` | 恢复已停用的 `1.0.0`。MySQL 关闭时返回不可用 |
| `GET /api/admin/tool-registries` | 最近登记的工具目录，默认 50 条，最多 100 条。含停用。不读参数结构。MySQL 关闭时返回不可用 |
| `POST /api/admin/tool-registries` | 登记一条工具目录，版本固定 `1.0.0`。不执行工具，也不写权限。没有对应代码实现时运行层仍不注册。MySQL 关闭时返回不可用 |
| `POST /api/admin/tool-registries/{toolId}/disable` | 停用仍启用的目录。运行层 `listEnabled` 不再返回。MySQL 关闭时返回不可用 |
| `POST /api/admin/tool-registries/{toolId}/restore` | 恢复已停用的目录。MySQL 关闭时返回不可用 |
| `GET /api/admin/tool-permissions` | 最近登记的工具权限规则，默认 50 条，最多 100 条。含停用。不读 conditions。MySQL 关闭时返回不可用 |
| `POST /api/admin/tool-permissions` | 登记一条工具权限。空白租户/角色按 `*`，空白优先级按 100，conditions 固定空。不执行工具。MySQL 关闭时返回不可用 |
| `POST /api/admin/tool-permissions/{toolId}/disable` | 停用仍启用的规则。空白租户/角色按 `*`。不执行工具。MySQL 关闭时返回不可用 |
| `POST /api/admin/tool-permissions/{toolId}/restore` | 恢复已停用的规则。空白租户/角色按 `*`。不执行工具。MySQL 关闭时返回不可用 |
| `POST /api/admin/tool-permissions/{toolId}/priority` | 改优先级，不改决定与启用。空白租户/角色按 `*`。MySQL 关闭时返回不可用 |
| `GET /api/admin/retention-policies` | 最近登记的数据保留策略，默认 50 条，最多 100 条。含停用。不执行清理。MySQL 关闭时返回不可用 |
| `POST /api/admin/retention-policies` | 登记一条数据保留策略。不执行清理。MySQL 关闭时返回不可用 |
| `POST /api/admin/retention-policies/{dataType}/disable` | 停用仍启用的策略。空白范围按 `*`。不执行清理。MySQL 关闭时返回不可用 |
| `POST /api/admin/retention-policies/{dataType}/restore` | 恢复已停用的策略。空白范围按 `*`。不执行清理。MySQL 关闭时返回不可用 |
| `GET /api/admin/task-schedules` | 最近登记的任务调度，默认 50 条，最多 100 条。含停用，带下次/上次触发与最近状态。登记时算下次触发；触发在用户进程。MySQL 关闭时返回不可用 |
| `POST /api/admin/task-schedules` | 登记一条任务调度。cron 和延迟二选一，归属用户必填。登记时算好下次触发；触发在用户进程（`agentscope.schedule.enabled`）。MySQL 关闭时返回不可用 |
| `POST /api/admin/task-schedules/{scheduleId}/disable` | 停用仍启用的调度。下次触发时间不动。MySQL 关闭时返回不可用 |
| `POST /api/admin/task-schedules/{scheduleId}/restore` | 恢复已停用的调度，按现在重算下次触发（不补触发）。没有归属用户的调度不能恢复。MySQL 关闭时返回不可用 |
| `GET /api/admin/operation-audits` | 最近的后台操作，默认 50 条，最多 100 条。MySQL 关闭时返回不可用 |
| `GET /api/admin/safety-interventions` | 最近的安全干预，默认 50 条，最多 100 条。不含用户原文。MySQL 关闭时返回不可用 |
| `POST /api/admin/operation-audits` | 登记一条后台操作。不写前后快照，也不改业务结果。其它成功写入也会自动记一行。MySQL 关闭时返回不可用 |
| `POST /api/admin/deletion-requests/{requestId}/decision` | 把待处理的删除请求改成 `APPROVED` 或 `REJECTED`。不执行删除 |
| `GET /api/admin/eval-datasets` | 最近登记的评测数据集，默认 50 条，最多 100 条。含停用。不带回用例。MySQL 关闭时返回不可用 |
| `POST /api/admin/eval-datasets` | 登记一个评测数据集，版本固定 `1.0.0`。不执行。MySQL 关闭时返回不可用 |
| `POST /api/admin/eval-datasets/{datasetId}/disable` | 停用仍启用的 `1.0.0`。停用后不再开跑。不删用例。MySQL 关闭时返回不可用 |
| `POST /api/admin/eval-datasets/{datasetId}/restore` | 恢复已停用的 `1.0.0`。MySQL 关闭时返回不可用 |
| `POST /api/admin/eval-datasets/{datasetId}/cases` | 给该数据集的 `1.0.0` 追加一条用例。数据集不存在时返回找不到。不执行 |
| `POST /api/admin/eval-runs` | 为该数据集的 `1.0.0` 登记一次执行，记下用例条数。状态停在 `RUNNING`。不调用模型 |
| `POST /api/admin/eval-runs/{evalRunId}/score` | 给仍在跑的执行写入通过数和通过率，改成 `SUCCEEDED`。不调用模型。MySQL 关闭时返回不可用 |
| `GET /api/admin/prompts/status` | 只读 Prompt 状态：管理进程按 `agentscope.nacos.*` 配置直接读 Nacos 当前 latest（4 条纳管键）并按静态规则校验，返回来源/版本/校验/简短错误/代码兜底可用；不返回模板正文，不代表用户进程内存。Nacos 未配置或拉取失败不抛错，显示兜底/失败类别。唯一编辑源是 Nacos 控制台 Prompt 管理，本进程不提供编辑/发布接口。见 `docs/prompt-nacos-落地.md` |

业务接口要带 `X-Caller-Token`，值来自 `AGENTSCOPE_ADMIN_TOKEN`（配置项 `agentscope.admin.token`），和用户进程的 `AGENTSCOPE_CALLER_TOKEN` 分开。不能共用 `agentscope.caller.token`，否则同进程加载的 `AGENTSCOPE_CALLER_TOKEN` 会盖掉管理令牌。没配或对不上时 HTTP 401。存活和就绪不校验。这不是用户登录。

成功的写入接口会再记一行 `operation_audit`。操作人来自 `X-Operator-Id`，没有时是 `admin`。查询、手工 `POST /api/admin/operation-audits` 和业务失败不自动记。审计写失败不改变这次接口结果。MySQL 关闭时跳过。

扫描包只有 `com.zhu.admin`。另外显式引入 `AuditQuery`、待办目录和 MySQL 打开时的 Mapper 配置，不引入 `AuditRecorder`、`SafetyInterventionRecorder`。旧管理端审批 API 已硬删。干预写入仍在用户进程。用户进程不依赖本模块，管理接口不会混进对话进程。

## 还没有

用户账号登录。本进程不提供聊天接口，也不在批准后执行工具，也不按保留策略清理数据，也不按已登记的调度去触发任务（触发面在用户进程），也不在批准删除后真正删数据。仓库不放模型单价，也不放调用方令牌。管理端业务旋钮白名单仍为空，扩键改 `classpath:nacos-allowlist.yml`；连接与密钥见 `agent-admin-infra.yaml`。Gate ASK 活单在用户进程，见 `docs/approval-hard-delete-落地.md`。
