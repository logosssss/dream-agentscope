# agent-semantic

产品语义。工具目录、权限决定和提示词契约放在这里。运行层只许依赖 `contract` 包，接入层可以依赖 `api`。

坐标：`com.zhu:agent-semantic`。包名：`com.zhu.semantic`。

## 依赖

依赖 `agent-common` 和 `agentscope-extensions-nacos-prompt`。默认权限实现用到 Spring Boot 的条件装配。管理进程不依赖本模块，所以不带这个客户端。

不能依赖 `agent-runtime`、`agent-access`。否则产品语义会被执行流程和 HTTP 细节污染。

## 包

### `contract`：给运行层的缝（按域分包）

| 包 | 类型 | 作用 |
| --- | --- | --- |
| `contract.product` | `ProductSemanticProvider`、`CompletionCriteria`、`PersonaContract` | 产品语义、停止条件、锁定人格 |
| `contract.tool` | `ToolDescriptor`、`ProductTool` | 工具描述与可注册实现 |
| `contract.permission` | `PermissionDecision`、`PermissionRuleService`、`UnconditionalPermissionCatalog`、`UnconditionalToolRule` | 工具权限决定；可带工具入参；无条件规则目录给引擎 PermissionContext |
| `contract.safety` | `RiskLevel`、`CrisisPrompt`、`SemanticRiskJudge` | 安全档、危机话术、语义风险判定 |

`agentId()` 是状态命名空间，不是展示名。改展示名不能改这个值，否则旧会话会对到空状态。

### `api`：给接入层的缝（按域分包）

| 包 | 类型 | 作用 |
| --- | --- | --- |
| `api.prompt` | `PromptService`、`PlatformPrompt` | 按 key 取提示词；请求没带系统提示词时的键和兜底 |
| `api.tool` | `ToolCatalogService`、`NoToolCatalog`、`ToolRegistryCatalog`、`ToolRegistrySummary`、`ToolPermissionCatalog`、`ToolPermissionSummary` | 工具目录与权限登记缝；MySQL 关闭时目录为空实现 |

### `config`（按域分包，与 `contract` 对齐）

| 包 | 类型 | 作用 |
| --- | --- | --- |
| `config`（根） | `SemanticConfig` | 打开 `PermissionProperties` 绑定；不在这里创建执行组件 |
| `config.permission` | `PermissionProperties`、`PermissionMapperConfig`、`ConfiguredPermissionService`、`ConfiguredUnconditionalPermissionCatalog` | Nacos/yml 权限规则；MySQL 关闭时的配置态权限与无条件目录；打开 MySQL 时才扫权限 Mapper |
| `config.safety` | `AbsentSemanticRiskJudge`、`ClasspathCrisisPrompt` | 不连网的风险判定；危机话术从 classpath 读 |

不再保留 `config.product`：搭子人格 / `ProductSemanticProvider` 实现在 `agent-products/agent-product-companion`。

`ConfiguredPermissionService`：MySQL 关闭时按 `agentscope.permission.rules` 匹配。没有命中时一律 `ALLOW`。

`StoredPermissionService`：MySQL 打开时改为读 `tool_permission`。配置里的规则不再参与。表由 [`agent-db`](../../agent-platform/agent-db/README.md) 的 Flyway `V4__tool_permission.sql` 创建。`conditions` 解释 UTC 时分窗 `after` / `before`，以及参数长度 `maxLen` / `minLen`（与时间窗取与）；不能识别的 JSON 仍跳过整条。缺参数按长度 0。命中的 `decision` 写错时这次调用失败，不当成允许。容器里两种实现不会同时存在。

`StoredToolCatalog`：MySQL 打开时读 `tool_registry` 的启用行，表由 `V6__tool_registry.sql` 创建。空白标识跳过。表是空的则目录为空。参数结构只保存在表里，不参与注册。没有对应 `ProductTool` 时运行层仍不把名字交给模型。`V32__echo_text_tool.sql` 种子插入 `echo_text` 目录行，以及全局 `ASK` 权限。`V35__knowledge_search_tool.sql` 种子插入 `knowledge_search`，全局 `ALLOW`；实现在运行层。

### `application`（按域分包）

| 包 | 类型 | 作用 |
| --- | --- | --- |
| `application`（根） | `package-info` | 实现包说明；运行层不允许依赖这里 |
| `application.prompt` | `PromptAppService` | 实现 `PromptService`；外部模板 `{{变量}}` 替换与 fallback |
| `application.tool` | `MysqlToolRegistryCatalog`、`StoredToolCatalog`、`CatalogQueryLimits` | 工具目录登记/只读目录；列表 limit 归一 |
| `application.permission` | `StoredPermissionService`、`StoredUnconditionalPermissionCatalog`、`MysqlToolPermissionCatalog` | MySQL 打开时的权限判定与登记；无条件目录 |

`PromptAppService` 实现 `PromptService`。外部模板用 `{{变量}}` 替换：变量值先取来源默认值（Nacos `Prompt.variables` 里带默认值的变量），调用方传入的变量优先覆盖；当前 4 个业务调用方传空变量，所以使用 Nacos 变量列表的默认值（示例值）。来源缺失、空白、抛错，或渲染后仍残留 `{{` / `}}`（变量无默认值、占位符未闭合）时返回 fallback，并打一条只含 key 的警告。不把占位符原文交给模型。fallback 为空则拒绝。容器里只能有一个 `PromptService`。`PromptTemplates` 是运行时与管理端状态页共用的模板规则与渲染；`PlatformPrompt.MANAGED` 登记 4 条纳管键与展示名/用途。

### `infrastructure.nacos`

`PromptSource` 是外部原文的缝。`agentscope.nacos.server-addr` 为空时用 `AbsentPromptSource`，始终返回 null，不访问网络。配了地址才注册 `NacosPromptSource`，两者不要同时存在。`NacosPromptSource` 委托 `NacosPromptCache`：启动预订阅 4 条纳管键（`subscribePrompt(key, null, null, listener)` 跟随 `latest`），事件热更新缓存；订阅失败不缓存、下次读取重试；未命中不缓存空哨兵。`NacosPromptAccesses` 封装 Nacos AI 客户端，**不使用** Agentscope `NacosPromptListener`（其空哨兵缓存与无版本）。监听器建不起来或拉取失败时，`PromptService` 仍用 fallback。不做动态配置、服务发现；提示词客户端不装配 MCP。地址、命名空间和账号只来自环境变量。

**唯一编辑源是 Nacos 控制台 Prompt 管理**。`prompt.companion.system`、`prompt.rag.system`、`prompt.docs.system`、`prompt.eval.judge.system` 这 4 条不在仓库保存模板文件，也不再有仓库→Nacos 发布器（`NacosPromptPublisher` / `PromptRelease` / `PromptSink` / `PromptTemplateCheck` 已删除）；`src/main/resources/prompts` 只剩安全危机话术 `prompt.safety.crisis.md`（classpath 读取，不进 Nacos）。4 条代码兜底分别在 `PlatformPrompt.SYSTEM_FALLBACK`、`RagPrompt.SYSTEM`、`DocsAskPrompt.SYSTEM`、`DashScopeLlmJudgeClient.SYSTEM`，测试保证非空且静态无占位符。

管理端只读状态：`PromptStatusInspector` 由管理进程用 `NacosPromptAccesses.open(...)` 后直接 `getPrompt(key)` 读 Nacos 当前 latest 并校验，返回 `PromptStatusView`（来源/版本/校验/简短错误/代码兜底可用），不返回模板正文、不代表用户进程内存；接口 `GET /api/admin/prompts/status` + `web-admin` 的「Prompt 状态」页。

运行层的架构测试禁止依赖本模块的 `application` / `infrastructure`，并禁止依赖产品实现包 `com.zhu.product..`（与契约包 `contract.product` 不同）。  
业务工具按归属：`echo_text` 等产品工具在 **`agent-products/agent-product-companion`**；需要嵌入或向量的平台工具（如 `knowledge_search`）仍在运行层。

本模块（S1）只保留契约、`api`、共享权限/提示词/目录存储；不再放具体产品实现。

危机话术键是 `prompt.safety.crisis`，由 `ClasspathCrisisPrompt` 从 classpath 读取，不走 Nacos。`AbsentSemanticRiskJudge` 不连网，一律返回普通陪伴。MySQL 关闭时目录为空；打开时目录来自 `tool_registry`。

## 还没有

`conditions` 已解释 UTC 时分窗（`after` / `before`）和参数长度（`maxLen` / `minLen`）。审批中间件把 `ToolUseBlock` 入参交给判定；配置实现仍忽略入参。`param_schema` 只保存，不参与注册。动态配置、服务发现不走这次的提示词客户端；MCP 装配见用户进程 `docs/mcp-落地.md`。提示词发布不在进程启动时发生，也没有仓库发布入口；4 条业务提示词在 Nacos 控制台 Prompt 管理维护（见 `docs/prompt-nacos-落地.md`）。危机话术在 `prompts/prompt.safety.crisis.md`，只从 classpath 读。`SemanticRiskJudge` 的生产实现不连网，一律普通陪伴。真正的模型判定以后再换。工具名、JSON 结构和安全护栏留在代码里。管理端可通过 `ToolRegistryCatalog` / `POST /api/admin/tool-registries` 登记目录行，以及 `ToolPermissionCatalog` / `POST /api/admin/tool-permissions` 登记权限（conditions 固定空，长度条件需直接写表）。仍不在批准后执行工具。
