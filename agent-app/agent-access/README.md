# agent-access

接入层。认证之后的 HTTP 入口、线程上的租户用户，以及把请求交给 `AgentExecutor`。本模块不构造 `HarnessAgent`。

坐标：`com.zhu:agent-access`。包名：`com.zhu.access`。

## 依赖

依赖 `agent-common`、`agent-readmodel`、`agent-semantic`、`agent-runtime`、`agent-state`、`agent-vector`、`agent-object-store`、`agent-cache-api`、`spring-boot-starter-web`、`spring-boot-starter-data-redis`（仅就绪等类型）、`mybatis-plus-spring-boot3-starter`。租户/额度/附件/反馈/待办等用户热路径在本模块本地实现。缓存业务走 `CacheFacade`；Redis 建连由启动模块引入 `agent-cache-redis`。MySQL 关闭时不扫描 Mapper。

租户、成员、登录凭据、额度、用量、附件、待办、反馈、删除请求这些**多进程共用表**的 entity 与 Mapper 在 `agent-readmodel`，本模块只写 application 层逻辑；同表不再各写一份（见 [`agent-platform/agent-readmodel/README.md`](../../agent-platform/agent-readmodel/README.md)）。

架构测试（`ArchitectureTest`）：

- **`access` 全包**不得依赖 `io.agentscope..`（ArchUnit `ACCESS_MUST_NOT_TOUCH_AGENTSCOPE`）。  
- **`access` 不得**依赖 `runtime.infrastructure..`（经 `AgentExecutor` / `PendingAskFacade` / `WakeupPort`；ArchUnit `ACCESS_MUST_NOT_TOUCH_RUNTIME_INFRASTRUCTURE`）。  

- **`access.api.controller`** 不得依赖 `..infrastructure.persistence..`。  
- 审批 HTTP / 决定编排只依赖 `PendingAskFacade`，access 内不得再出现 `io.agentscope`。  
接入层零 AgentScope 终态见 [`docs/engineering-module-review.md`](../../docs/engineering-module-review.md)。

## 包

| 包 | 类型 | 作用 |
| --- | --- | --- |
| `api.controller` | `LivenessController` | `GET /health/live`。只表示进程还在，不查数据库和模型 |
| `api.controller` | `ReadinessController` | `GET /health/ready`。生产探测 MySQL、Redis、Milvus，任一项失败 HTTP 503 |
| `api.controller` | `ChatController` | `POST /api/chat` 同步 JSON；`POST /api/chat/stream` 输出 SSE（WEB / ChatUi）。显式 `channel=API` → 400。不覆盖过滤器写入的线程身份 |
| `api.controller` | `ApiAgentChatController` | `POST /api/agent/chat`、`POST /api/agent/chat/stream`（API Channel）。鉴权与 WEB 同：Caller + Bearer；身份只来自登录会话 |
| `api.controller.internal` | `WakeupController` | `POST /api/internal/wakeups` 学习入口；只依赖 `WakeupPort`；须 `X-Wakeup-Token`；disabled 时 503。见 `docs/wakeup-落地.md` |
| `api.dto.internal` | `WakeupRequest` | 内部唤醒入参：`userId` / `sessionId` / `agentId` |
| `api.controller` | `ApprovalController` | `GET /api/approvals/pending` 读进程内 Gate ASK 待确认（id=工具调用 id，含 sessionId）；`GET /api/approvals/{approvalId}` 只查活单；`POST /api/approvals/{approvalId}/decision` 本人决定后驱动框架续跑（ConfirmResult），通道固定 WEB。旧表已硬删 |
| `application.chat.approval` | `ApprovalDecisionAppService` | 人批决定编排：只调运行层 `PendingAskFacade.decideAndResume` |
| `api.dto.chat` | `PendingApproval` / `ApprovalDecisionRequest` / `ApprovalDecisionView` / `ApprovalDetail` | 待确认摘要；用户决定入参（无审批人）；决定回传摘要；单张详情 |
| `api.controller` | `NotificationController` | `GET /api/notifications` 固定空列表；`GET /api/notifications/{id}` 固定找不到。审批通知表已硬删；路由保留 |
| `api.controller` | `SessionController` | `GET /api/sessions` 列出活动会话；`GET /api/sessions/{sessionId}` 看元数据（不含正文）；`GET /api/sessions/{sessionId}/messages` 按 seq 升序拉气泡 |
| `api.dto.chat` | `SessionDetail` | 详情一行：状态、最近运行、轮数和最近活动时间 |
| `api.controller` | `RunController` | `GET /api/runs` 列出本人本租户已经结束的运行；`GET /api/runs/{runId}` 看一次运行、步骤和开始结束时间。不返回全文 |
| `api.dto.chat` | `RunSummary` / `RunDetail` / `RunStepSummary` | 列表一行短摘要；详情另带步骤类型、工具名、状态和开始结束时间 |
| `application` | `RunQuery` / `MysqlRunQuery` | 按用户和租户读 `agent_run`。详情再读步骤。MySQL 关闭时没有实现 |
| `api.controller` | `LoginController` | `POST /api/register` 注册并登录；`POST /api/login` 密码登录；`POST /api/logout` 删掉令牌。仍要调用方令牌 |
| `api.controller` | `WxLoginController` | `GET /api/auth/config`、`POST /api/auth/wx/ticket`、`GET /api/auth/wx/ticket/{ticketId}` 走统一响应。`POST /api/public/auth/wx/confirm` 给小程序，不带调用方令牌 |
| `api.controller` | `MeController` | `GET /api/me` 看这次请求的租户和用户。不签发令牌 |
| `api.dto.auth` | `CurrentUser` | 当前身份。显示名和状态在 MySQL 关闭时为空 |
| `api.dto.chat` | `SessionSummary` / `ChatMessageItem` / `ChatRequest` | 会话列表一行；气泡；对话 HTTP 入参（`channel` 空则 `WEB`） |
| `api.dto.auth` | `LoginRequest` / `LoginResponse` | 账号和密码。响应带显示名。没有 JWT |
| `api.dto.attachment` | `AttachmentRequest` / `AttachmentRefRequest` / `AttachmentContent` | 附件登记、引用与下载回传 |
| `api.dto.knowledge` | `KnowledgeBaseCreateRequest` / `KnowledgeBaseDetail` / `KnowledgeDocumentDetail` / `KnowledgeDocumentUploadRequest` | 知识库与文档入参、详情 |
| `domain.channel` | `AccessChannel` | `WEB` / `IM` / `API`。只描述请求从哪进来 |
| `infrastructure.security` | `CallerTokenFilter` | `X-Caller-Token` 对上 `AGENTSCOPE_CALLER_TOKEN` 才放行。存活、就绪、小程序确认和 `/api/internal/wakeups` 除外 |
| `infrastructure.security` | `WakeupTokenFilter` | 只拦 `/api/internal/wakeups`；`X-Wakeup-Token` 对上 `AGENTSCOPE_WAKEUP_TOKEN`。其它路径放行 |
| `infrastructure.security` | `AccessIdentityFilter` | 只认 `Authorization: Bearer` 登录会话。请求头里的租户和用户不采用 |
| （缓存层） | 见 `agent-cache-api`：`CacheFacade` | 额度、幂等、限流、会话列表和登录会话经门面；实现在 `agent-cache-redis` |
| `application.auth.session` | `UserLoginService`、`LoginSessionCodec`、`ClientAccountService`、`CurrentUserQuery` | 签发/删除 Redis 登录会话；密码注册登录与微信建号；看当前身份。Redis 失败 503。不接受自报用户，不读剩余 TTL |
| `application.chat` | `ChatAppService`、`ApiChatAppService` | WEB 对话编排；API 对话编排（额度动作码仍 `chat`/`chat-stream`） |
| （运行层） | 见 `agent-runtime`：`ChannelGateway`、`ApiChannel`、`WakeupCoordinator` 等 | Channel / SessionTurnGate / room 归一化 / Wakeup 已下沉；access 只保留 HTTP + 应用端口 |
| `application.chat.session` | `SessionIndex`、`SessionListService`、`SessionMetaStore`、`SessionOwnerGate` 及空/MySQL 实现 | 会话列表缓存与归属；列表键 `session-list:{tenant}:{user}`，五分钟 |
| `application.chat.message` | `ChatMessageStore` 及空实现 | 会话气泡读写缝 |
| `application.chat.run` | `RunLog`、`RunQuery`、`RunStep`、`ConcurrentRunGuard` 及实现 | 运行落库、步骤与租户并发占位 |
| `api.controller` | `QuotaController` | `GET /api/quota` 看当日已用量和上限。不扣额度 |
| `api.dto.account` | `QuotaSnapshot` / `QuotaMeter` | 请求、token、费用微单位和同时运行的已用量与上限 |
| `application` | `QuotaGuard`、`RedisDailyTokenAccumulator`、`RedisDailyCostAccumulator`、`SessionTurnGuard`、`ConcurrentRunGuard` | 请求额度键 `quota:{tenant}:{user}:{yyyyMMdd}`；token 键 `quota-tokens:...`；费用键 `quota-cost:...`。会话短锁 `turn:{tenant}:{user}:{session}`，结束即释放。同时运行键 `concurrent:{tenant}`，结束减一 |
| `application.auth.gate` | `AccessAccountGate`、`OpenTenantGate`、`OpenTenantUserGate` | 对话以外先过登录会话里的租户和用户；MySQL 关闭时已有会话放行、不查 `tenant_user`，打开后改走目录 |
| `application.auth.wx` | `WxLoginService`、`WxRemote`、`WxWeixin` | 网站出票、小程序确认与微信 HTTP；`access_token` 经 `CacheFacade.kv` 共享 |
| `api.controller` | `KnowledgeController` | `POST/GET/DELETE /api/kb`，列表带建库时间；`GET /api/kb/limits` 当前生效上限（multipart 实际文件上限 + 可热更的正文上限）；`GET /api/kb/{kbId}`；`GET /api/kb/{kbId}/documents`；`GET /api/kb/documents/{docId}` 最新一版状态和时间，不读正文；`POST /api/kb/documents` JSON 正文；`POST /api/kb/documents/file` multipart（PDF/DOCX/XLSX/PPTX/HTML/纯文本，同步抽取，上限取 Nacos）；status / reindex / `DELETE` 文档。立即返回 PENDING |
| `api.controller` | `AttachmentController` | `GET /api/attachments` 列出本人本租户仍启用的附件；`GET /api/attachments/{id}` 看 MIME、大小和创建时间；`POST /api/attachments` JSON 只登记元数据；`POST /api/attachments/file` multipart 写入 `ObjectStore`（≤5MB）；`POST /api/attachments/{id}/disable` 改成 `DELETED`；`POST /api/attachments/{id}/restore` 改回 `ACTIVE`；`GET /api/attachments/{id}/content` 下载正文；`GET /api/attachments/{id}/refs` 列出引用和挂上的时间；`POST /api/attachments/{id}/refs` 挂引用 |
| `api.controller` | `DeletionRequestController` | `GET /api/deletion-requests` 列出本人本租户的删除请求；`GET /api/deletion-requests/{requestId}` 看一条，含提出时间；`POST /api/deletion-requests` 登记待处理。不批准，也不真正删除 |
| `api.controller` | `FeedbackController` | `GET /api/feedback` 列出本人反馈；`GET /api/feedback/{id}` 看一条，含创建时间；`POST /api/feedback` 登记 1 到 5 的评分。不核运行，也不收文件 |
| `api.controller` | `UsageController` | `GET /api/usage` 列出本人本租户的 token 用量；`GET /api/usage/{id}` 看一条，含记账时间。不带提示词，也不改金额 |
| `api.controller` | `TaskController` | `GET /api/tasks` 列出本人本租户的同步任务；`GET /api/tasks/{taskId}` 看一次任务的开始结束时间。不读参数，也不是待办 |
| `api.dto.account` | `TaskSummary` / `TaskDetail` / `TodoRequest` / `FeedbackRequest` / `DeletionRequest` | 任务、待办、反馈与删除请求入参或摘要 |
| `application` | `TaskQuery` / `MysqlTaskQuery` | 按用户和租户读 `agent_task`。详情再带开始结束时间。MySQL 关闭时没有实现 |
| `application` | `AttachmentAppService` | 先写对象再登记。`storage_type` 跟实现走。路径 `att/{tenant}/{user}/{id}/{fileName}`。目录不可用或超限不写对象。登记失败尝试回滚对象。下载只读本人 `att/` 或 `kb/` 对象键，JSON 声称的盘路径不读 |
| `application` | `KnowledgeAppService`、`KnowledgeIndexLauncher`、`KnowledgeDocumentExtractor`、`KnowledgeTextFileReader` | 落库后 `@Async` 发布 `DOCUMENT_INDEX`。文件上传先按格式同步抽取正文（PDF 逐页 / DOCX 段+表 / XLSX 工作表键值行 / PPTX 逐页 / HTML 去脚本样式 / 纯文本），失败即拒绝、不落库；正文上限读 `KnowledgeProperties`（Nacos `agentscope.knowledge.max-content-bytes`，默认 2MB，可热更）。原始字节写入 `ObjectStore`，附件 `storage_type` 跟实现走，路径为业务对象键并挂 `DOCUMENT`。删除先清向量和对象再删 MySQL。对象删失败不挡删行。MySQL 关闭时建库不可用 |
| `infrastructure.persistence.session` | `SessionMetaMapper`、`MysqlSessionMetaStore`、`MysqlSessionTurnCount` | 会话元数据与成功轮次；轮次人设检查用，不占锁 |
| `infrastructure.persistence.message` | `ChatMessageMapper`、`MysqlChatMessageStore` | 会话气泡双写与按 seq 查询 |
| `infrastructure.persistence.run` | `AgentRunMapper`、`AgentRunStepMapper`、`MysqlRunLog` | 运行与步骤落库 |
| `infrastructure.persistence.task` | `AgentTaskMapper`、`MysqlAgentTaskLog` | 同步任务开始/结束落库 |
| `infrastructure.persistence.entity.*` | `SessionMeta` / `ChatMessage` / `AgentRun*` / `AgentTaskRow` | 与上列域平行的行映射 |

`/api/chat` 返回 `ApiResult<AgentResponse>`。`/api/chat/stream` 的 `Content-Type` 是 `text/event-stream`，每条 `data` 是 `AgentStreamEvent`（`type`、`text`）。两条路径走 **ChatUi / WEB**；请求体显式 `channel=API` 返回 400，须改走 `/api/agent/chat*`。`/api/agent/chat` 与 `/api/agent/chat/stream` 请求体字段与 WEB 同源，通道固定记为 `API`（Harness `channelId=api`），额度仍用 `chat` / `chat-stream`。专题见 `docs/api-channel-落地.md`。WEB 两条路径共用同一份请求体：

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `text` | 是 | 用户输入，对应 `userText` |
| `userId` | 是 | 请求体和 `X-User-Id` 都空时拒绝。搭子按用户切开 |
| `sessionId` | 是 | 缺了由运行层拒绝 |
| `tenantId` | 否 | 有值以请求体为准；空则用 `X-Tenant-Id` |
| `channel` | 否 | 空则 `WEB`。不传给运行层 |
| `agentId` | 否 | 空则用 `agentscope.runtime.agent-id` |
| `systemPrompt` | 否 | 已忽略。人设按 `prompt.companion.system` 读取，读不到用仓库兜底 |

线程上下文只是接入层副本。执行身份以 `AgentRequest` 里的字段为准。

`agentscope.access.daily-limit` 和 `per-minute` 默认是 0，表示不限制。MySQL 打开且该租户有启用的 `REQUESTS` / `DAILY` 行时，当日请求用这一行的上限，0 仍表示不限额；没有行时用进程配置。有启用的 `TOKENS` / `DAILY` 时，入口只读 Redis 当日已用量（`quota-tokens:{tenant}:{user}:{day}`），达到上限拒绝对话；用量在模型记账后由 `RedisDailyTokenAccumulator` 累加 input+output。有启用的 `COST` / `DAILY` 时同理读 `quota-cost:...`（金额微单位 ×1e6）；计价写 `token_usage` 后由 `RedisDailyCostAccumulator` 累加。分钟限流仍是进程配置。计数仍在 Redis，不把已用量写回这张表。查这行失败返回 `UNAVAILABLE`，不改用进程配置。当日请求计数通过后写 `quota_usage_log`，数量是 1，不填运行标识。不限额时不写。流水写失败不改变这次请求，超限的那一次不记。带了 `X-Request-Id` 时，十分钟内的重复提交返回冲突，不再执行第二次。同一租户、用户、会话进行中时，再来一轮也返回冲突，调用结束就释放。有启用的 `CONCURRENT_RUNS` / `CURRENT` 时，同一租户同时进行的对话不能超过这一行；占位键 `concurrent:{tenant}`，结束减一，进程崩溃后靠过期放开。Redis 不保存 Agent 状态或沙箱快照。`GET /api/quota` 只读这些 Redis 计数和租户上限，不增加计数，也不写流水。没有租户行时请求上限用进程配置，其它项上限为空。Redis 在额度、幂等、限流、占锁或并发占位时失败，请求返回 HTTP 503，错误码 `UNAVAILABLE`，不执行对话，也不改查 MySQL 或内存。释放锁或归还占位失败不改变已经生成的回复，键靠过期时间放开。

会话列表是另一条路。`agent_session_meta` 由用户进程的 Flyway 建立，标题最多 40 个字符，不存正文。`GET /api/sessions` 先过账号门，再读 Redis，没有或 Redis 不可用时查这张表。`GET /api/sessions/{sessionId}` 不走列表缓存，直接查库，带最近运行和轮数。别人的标识按找不到处理。对话在占锁成功后写入；删缓存失败不改变已经开始的对话。MySQL 打开时，同一租户下的 `sessionId` 已被其他用户占用则返回冲突。MySQL 关闭时不查归属，这只出现在测试里。成功对话会双写 `chat_message`（user + assistant）；写失败不改变回复。`GET /api/sessions/{sessionId}/messages` 先确认本人会话，再按 seq 升序返回，默认 100 条、最多 200。

同一次对话结束时写 `agent_run`。同步路径用回复上的运行标识；流式路径由接入层生成，因为事件里没有标识。输入和输出只留 40 个字符的摘要，异常只留类型名。写失败不改变回复。成功、失败或取消后，把这个标识填进会话的 `last_run_id`。`API` 通道的触发类型是 `API`，页面和即时通讯是 `USER`。`GET /api/runs` 列出当前用户在这个租户下已经结束的运行，默认 50 条，最多 100 条。只带短摘要，不读步骤，也不返回异常原文。`GET /api/runs/{runId}` 先确认这次运行属于当前用户和租户，再读 `agent_run_step`，并返回开始和结束时间。列表仍不带这两项。别人的标识按找不到处理。步骤只带序号、类型、工具名和状态，不带回参数、耗时或 token。MySQL 关闭时返回不可用。

同一次运行再写 `agent_run_step`。同步路径只有一步推理。流式路径按看到的顺序记下工具开始和待确认，工具名不含参数，最后补一步推理。取消的推理记成跳过。单步耗时和 token 先空着。

同步任务在执行前写入 `agent_task`，状态是 `RUNNING`，结束后改成 `SUCCEEDED` 或 `FAILED`。不存任务参数。开始记录失败时任务不执行。结束记录失败不改变已经跑完的结果。`GET /api/tasks` 列出当前用户在这个租户下的任务，默认 50 条，最多 100 条。不读 payload，也不是 `/api/todos`。`GET /api/tasks/{taskId}` 先确认这次任务属于当前用户和租户，再带开始结束时间。别人的标识按找不到处理。进行中的结束时间为空。MySQL 关闭时返回不可用。调度目录在管理端登记，运行配置 `agentscope.schedule.enabled` 打开后本进程按 `agentscope.schedule.interval-millis` 扫到期的行：先按乐观锁推进下次触发，再发布一条任务，结果写回 `last_fire_at` / `last_status` / `fire_count`。默认关。

跨会话记忆权威是用户工作区 `MEMORY.md`（Harness Memory）。情景/画像表与 `api.memory` **已硬删**（见 `docs/memory-hard-delete-落地.md`）；本模块不写记忆表。管理端无情景/画像 API。权威专题见 `docs/memory-longterm-落地.md`。

`POST /api/register` 用账号和密码建客户端用户并立刻签发会话。`POST /api/login` 核对密码。失败只说账号或密码不正确，HTTP 仍是 200。账号进配置的租户，默认 `demo`，该租户必须已登记且为 `ACTIVE`，否则 503。`userId` 随机生成。密码用 PBKDF2-HMAC-SHA256。微信扫码在密钥配齐时开启：网站 `POST /api/auth/wx/ticket` 出码，`GET /api/auth/wx/ticket/{ticketId}` 取会话，小程序 `POST /api/public/auth/wx/confirm` 交票号和 code，不带调用方令牌。同一个 openid 是同一个账号，不能用密码登录。票在 Redis，默认 5 分钟，确认后保留 2 分钟。签发的令牌写入 Redis，键是 `login-session:{token}`。不发 JWT。有效秒数读 `agentscope.access.login-session-seconds`，默认一天。后续请求带 `Authorization: Bearer <token>`，无效 401，Redis 失败 503。没带会话按未登录。请求头和对话请求体不能再指定用户。`POST /api/logout` 删掉会话键。`GET /api/me` 回这次会话里的租户和用户。MySQL 打开时带显示名和状态；关闭时这两项为空。不读剩余 TTL。除小程序确认外，调用方令牌仍然要过。MySQL 关闭时门对已有会话放行，只留给测试。注册和密码登录在 MySQL 关闭时返回不可用。

## 已交付（摘要）

- 登录会话 Bearer（非 JWT）；Caller 令牌；租户/用户 ACTIVE 门；额度与占锁（Redis 失败 503）
- 四个对话入口共用 `GateChain`：用户 → 租户 → 租户用户 → 会话归属 → 额度 → 并发名额，顺序只写一处；端口是 `TenantGate` / `TenantUserGate` / `SessionOwnerGate` / `QuotaGate` / `ConcurrentGate`，`QuotaGuard` 与 `ConcurrentRunGuard` 各实现一个
- `GateChainTest` 是本模块第一个纯单元测试：不 mock Redis，闸门用 lambda 替身，覆盖顺序、短路、未登录拦截、action 透传
- WEB `/api/chat*` 与 API Channel `/api/agent/chat*` + `/api-console`（[`api-channel-落地.md`](../../docs/api-channel-落地.md)）
- 流式 ASK → `PendingAskFacade`；`GET/POST /api/approvals*` 续跑；旧审批表/通知/`APPROVAL` 待办 **已硬删**（[`approval-hard-delete-落地.md`](../../docs/approval-hard-delete-落地.md)、[`permission-gate-落地.md`](../../docs/permission-gate-落地.md)）
- 会话/消息/运行/步骤/任务/用量/额度/待办/反馈/附件/删除请求/知识库 HTTP 面（细则见上文各段）
- 通知 API 固定空列表（硬删后口径）；Wakeup 内部 HTTP（默认关；[`wakeup-落地.md`](../../docs/wakeup-落地.md)）
- 调度触发面：TaskScheduleFirer 按 gentscope.schedule.enabled 扫到期行，乐观锁推进下次触发后发布任务（[ngineering-p9-schedule-落地.md](../../docs/engineering-p9-schedule-落地.md))
- 任务消费面：`application.task` 下的 `KnowledgeBackfillExecutor`（BACKFILL）/ `UsageReportExecutor`（REPORT）/ `RetentionBatchExecutor`（BATCH）实现运行层的 `AgentTaskExecutor` 端口（[`engineering-p10-task-handlers-落地.md`](../../docs/engineering-p10-task-handlers-落地.md)）
- 数据生命周期：`DeletionExecutionWorker` 真删、`RetentionSweeper` 真清理（默认关 + dry-run；[`engineering-p6-data-lifecycle-落地.md`](../../docs/engineering-p6-data-lifecycle-落地.md)）
- 图册流程：[`docs/diagrams/flows.md`](../../docs/diagrams/flows.md)

## 已知限制（刻意不做）

- 不做服务账号 / API Key；不做独立额度桶 `api-chat*`
- 不上 **产品** Remote Subagent / `mode=mq`（Remote 学习面见 [`remote-subagent-落地.md`](../../docs/remote-subagent-落地.md)）
- 同步 chat 遇 ASK **不登记**活单；通知路由保留但恒空/找不到
- 知识库上传不做 OCR、老式 `.doc/.xls/.ppt`、压缩包与版面还原（PDF/DOCX/XLSX/PPTX/HTML/纯文本已支持，见 [`docs/knowledge-multiformat-落地.md`](../../docs/knowledge-multiformat-落地.md)）；聊天 `attachment_read` 仍只 PDF/docx/纯文本；删除请求批准后真删（P6）；调度按 cron/延迟真触发（P9）
- 知识库文档管理增强（知识库重命名、读最新正文，见 [`docs/kb-document-management-落地.md`](../../docs/kb-document-management-落地.md)）、RAG 检索详情持久化与回读（[`docs/rag-retrieval-details-落地.md`](../../docs/rag-retrieval-details-落地.md)）、用户端 RAG 评测（[`docs/rag-eval-落地.md`](../../docs/rag-eval-落地.md)）；评测在发起时按 `rag-eval` 动作查一次额度、每题占租户并发名额，真实调用记账沿用现有用量表。评测裁判系统提示词经 `PromptService` 读 Nacos `prompt.eval.judge.system`（控制台唯一编辑源，取不到/含占位符回退 `DashScopeLlmJudgeClient.SYSTEM`），见 [`docs/prompt-nacos-落地.md`](../../docs/prompt-nacos-落地.md)
- 待办不核运行/任务是否存在；反馈不核运行、不收文件
- SSE 只转发运行层事件，接入层不调 `streamEvents`；通道枚举留在接入层
- 就绪检查只探测 Milvus 地址；集合由用户进程创建

- WEB 搭子聊天：`ChatRequest.attachmentIds`（先上传再带 id）；空正文补默认句；图片装本轮多模态；成功后挂 `MESSAGE` 引用；历史消息回填附件摘要

## 还没有

- JWT
- IM **消息**通道适配（扫码登录保持原状）
- `BACKFILL` 只扫「未成功」的文档，不看已归档的旧版本（要清旧版本得走删除）
- API Channel 随消息附件
