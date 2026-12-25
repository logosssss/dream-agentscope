# Bot 多平台接入（Koishi 通道网关 + Dream-SaaS 统一收口）落地

日期：2026-12-25  
状态：设计锁定；Dream-SaaS 业务接入层与 Koishi 插件骨架已落地；真实 QQ 官方机器人需用测试号/测试群联调。

## 一、目标与边界

目标：把当前使用 DSH 插件接入的 Bot（先 QQ，后续微信公众号/企业微信）统一收口到 Dream-SaaS 的 companion 搭子，复用当前项目的用户/租户、绑定、会话、记忆隔离、额度、用量、运行记录、Nacos Prompt/Skill/MCP、模型与工具治理。

最终选型（2026-12-25 修订）：

- **通道层采用 Koishi 独立进程**（`bot-gateway/`），不自研 Java 协议适配器，也不再走 WxJava 路线；
- **Dream-SaaS 只保留业务接入层**：Bot 注册、绑定码、外部用户绑定、群白名单、内部 bot 入口、群级会话模型与触发者归因；
- Koishi 核心与核心插件使用 MIT；生产不安装官方控制台插件，避免 AGPL-3.0 义务；
- 不把 Koishi 的 Agent、会话、长期记忆、额度体系接入 Dream-SaaS；Koishi 只做协议与可靠投递。

## 二、总体架构

```text
QQ 官方机器人（后续：微信公众号 / 企业微信）
        │ 平台协议（Koishi 适配器）
        ▼
Koishi bot-gateway（plugins/koishi-plugin-dream-saas）
  ├─ 消息事件过滤：只匹配配置的 platform + selfId；群聊是否要求 @ 由 BOT_GROUP_REQUIRE_MENTION 控制
  ├─ MySQL bot_gateway：入站去重 + 出站 outbox + 重试
  └─ HTTP + Caller Token + Bot HMAC
        ▼
Dream-SaaS POST /api/internal/bot/chat/stream
  ├─ 校验 bot_registry（enabled、channel、tenant）+ HMAC 防重放
  ├─ 单聊/群聊绑定、群白名单、@bot 判定
  └─ BotChatAppService：群级 scopeUserId + 触发者归因
        ▼
Dream-SaaS 搭子 / Nacos / 额度 / 用量 / 运行记录
        ▼
Koishi 出站 outbox → 平台主动发送
```

## 三、职责分工

| 层 | 负责 | 不负责 |
|---|---|---|
| Koishi 适配器 | QQ/微信/企微官方协议、连接/回调、消息事件、平台发送 | Agent、用户绑定、会话记忆、额度 |
| `koishi-plugin-dream-saas` | 群 @ 过滤、入站去重、outbox、重试、超长分段、调用内部入口、平台回发 | 平台加解密细节（由 Koishi 适配器处理）、业务身份解析 |
| Dream-SaaS 内部 bot 入口 | Bot HMAC 认证、绑定解析、单聊/群聊规则、群级 principal、额度/运行归因 | 协议回调验签、消息投递重试 |
| Dream-SaaS 业务层 | 绑定管理、Bot/群配置、MyBatis 表、会话与记忆隔离、API Channel 执行 | 通道协议实现 |

## 四、已确认的决策

| 项 | 结论 |
|---|---|
| 开源框架 | Koishi（长期薄通道网关）；未来 QQ / 微信公众号 / 企业微信用各自适配器 |
| 首发平台 | QQ 官方机器人（`@koishijs/plugin-adapter-qq`，测试号/测试群）；不用 OneBot 非官方协议 |
| 网关位置 | 主仓新增 `bot-gateway/`：Koishi 配置模板 + 本地插件 `koishi-plugin-dream-saas` + `bot_gateway` schema |
| 可靠投递 | Koishi 插件负责；MySQL **独立 schema `bot_gateway`**（不用 SQLite，不复用 Dream-SaaS 主库表） |
| 平台凭证 | Koishi 适配器配置/环境变量管理；Dream-SaaS 只存 `secret_ref` 引用的 HMAC 密钥名；密钥不进仓库、不进日志、不存明文 |
| 内部鉴权 | 现有 `CallerTokenFilter` 的 `X-Caller-Token` + Bot HMAC：`X-Bot-Timestamp`、`X-Bot-Nonce`、`X-Bot-Signature`；签名串 `timestamp + "\n" + nonce + "\n" + rawBody`，300 秒窗口 + nonce 防重放 |
| 外部用户绑定 | Web 登录生成一次性绑定码（10 分钟、每小时最多 5 个）；Bot 单聊发送 `绑定 <码>`；同一 bot 外部账号只能绑定一个平台用户；管理端可解绑 |
| 单聊 | 每个绑定一条持续 Bot 会话；运行时 userId = 平台用户，读写个人搭子记忆 |
| 群聊 | 每个外部群独立群会话；群必须由管理员加入 `bot_group` 白名单并启用；触发者必须已绑定；额度/用量/运行记录归触发者；运行时/会话/消息/记忆命名空间归稳定群级 principal，不读写个人长期记忆。`BOT_GROUP_REQUIRE_MENTION=false`（当前 B 方案，QQ 平台已开全量群消息）时不再要求 @；设为 `true` 恢复只回 @ |
| 一期能力 | 仅文本；Markdown 降级为平台可读文本/链接；附件、语音/图片识别、审批卡片、多 Agent 切换后置 |
| 回复方式 | 异步最终回复：Koishi 入站去重后快速确认，worker 聚合内部 SSE 最终文本，按 `replyChunkSize` 分段主动发送；不实时刷过程 |
| 可靠性 | `dream_bot_inbound` 唯一键 `(bot_id, external_msg_id)` 去重；`dream_bot_outbound` outbox；claim 条件更新防并发；失败指数退避、最大次数、`DEAD` + error_code 可查；重启不丢 PENDING 消息 |
| 过渡 | 按 Bot 逐个灰度：先用 QQ 测试机器人/测试群；后续微信公众号/企业微信切换时停用对应 DSH 插件，同一点只有一个接收方；DSH 插件保留作回滚 |

## 五、Dream-SaaS 数据库（V56，4 张业务表）

`agent-platform/agent-db/src/main/resources/db/migration/V56__bot_channel.sql`：

- `bot_registry`：`bot_id` 唯一、`tenant_id`、`channel`（wecom/wechat/qq）、`name`、`enabled`、`secret_ref`；
- `bot_bind_code`：只存绑定码 SHA-256、`tenant_id/user_id`、`expires_at`、`used_at`；
- `bot_user_binding`：唯一键 `(bot_id, external_user_id)`；解绑删除；
- `bot_group`：群白名单 `(bot_id, external_group_id)`、`enabled`。

全部通过 MyBatis-Plus Mapper 访问（`agent-readmodel` 的 `entity.bot`、`persistence.bot` 与 XML）；Bot 业务代码不使用 `JdbcTemplate`。

已删除此前自研的 `agent-app/agent-bot-adapter` 模块、`bot_inbound_message` / `bot_outbound_message` 及对应实体/Mapper/XML；通道可靠投递改由 `bot-gateway` 独立 schema 负责。

## 六、接口

### 用户端（登录态）

- `POST /api/bot/bind-codes`：生成一次性绑定码（返回 `code`、`expiresAt`）
- `GET /api/bot/bindings`：当前用户的外部账号绑定列表
- `DELETE /api/bot/bindings/{id}`：解绑当前用户自己的绑定

### 管理端（管理员登录态）

- `GET /api/admin/bots`：Bot 配置列表
- `POST /api/admin/bots`：登记/更新 Bot（botId、tenantId、channel、name、secretRef、enabled）
- `POST /api/admin/bots/{botId}/enable|disable`
- `GET /api/admin/bot-bindings`、`DELETE /api/admin/bot-bindings/{id}`
- `GET/POST /api/admin/bot-groups`、`POST /api/admin/bot-groups/{id}/enable|disable`

### 内部入口（Koishi 插件 → Dream-SaaS）

`POST /api/internal/bot/chat/stream`（SSE）

请求体：

```json
{
  "botId": "qq-test",
  "channel": "qq",
  "externalMsgId": "msg-001",
  "externalUserId": "user-openid",
  "externalChatId": "channel-openid",
  "chatType": "single",
  "mentioned": false,
  "text": "今天吃什么"
}
```

返回 `ChatSse` 格式的 `ServerSentEvent<AgentStreamEvent>`：`text_block_delta`、`agent_result`、`error` 等。

- `chatType=single`：Bot 校验 → `绑定 <码>` 消费绑定码；否则查绑定，未绑定返回引导文本，已绑定执行 `BotChatAppService.stream`
- `chatType=group`：校验 `bot_group` 启用、触发者绑定；`mentioned` 由适配器按 `BOT_GROUP_REQUIRE_MENTION` 决定是否作为入队条件（当前为 false，不要求 @）；以 `AgentRequest.scopeUserId=群级 principal` 执行，触发器通过额度/租户用户闸并归因 run/用量

## 七、Koishi 网关（`bot-gateway/`）

- `README.md`：部署/配置步骤
- `koishi.example.yml`、`.env.example`：配置模板（真实密钥只放环境变量）
- `sql/bot_gateway.sql`：`dream_bot_inbound`、`dream_bot_outbound`
- `plugins/koishi-plugin-dream-saas/src/index.ts`：
  - `ctx.on('message')` 入队（唯一键去重）；群聊 `@bot` 过滤；
  - 入站 worker 调内部 SSE 并聚合最终文本；
  - 分段写 outbox；出站 worker 用 Koishi Bot 发送；
  - 退避重试与 DEAD/error_code；
  - HMAC 与 Java `BotSignatureService` 同算法。

## 八、群聊共享会话模型

- `AgentRequest` 增加可选 `scopeUserId`：
  - `userId` = 触发者（平台真实用户）：过租户/租户用户闸、额度、用量与运行归因；
  - `scopeUserId` = 群级 principal（`bot-group-<hash>`）：运行时 userId、会话归属、消息历史、记忆命名空间。
- `GateChain` 会话归属检查使用 `runtimeUserId`；
- `ApiOutbound` / `AgentTurnSupport.context` 运行时身份用 `runtimeUserId`，`UsageMeter` 仍用触发者 userId；
- `TurnRecorder.completeScoped` 分离 run（触发者）与 session/message（群级 principal）；
- 结果：同一群多个绑定成员共享群上下文；任何人的个人长期记忆不被读取/写入；群级长期记忆是独立命名空间（是否关闭群级长期记忆可按后续需求决定）。

## 九、待办与已知缺口

1. **真实 QQ 官方机器人联调**：需要在 QQ 开放平台创建测试机器人、配置 Koishi `@koishijs/plugin-adapter-qq`、验证 `platform/selfId/channelId/messageId/atSelf` 字段与群聊 @ 语义；插件已编译通过，但尚未用真实测试号验收。
2. **Koishi 插件部署**：未接入现有 Java `agent-deploy.ps1`；生产需独立 Node 进程部署、进程守护、MySQL `bot_gateway` 备份、日志与监控。
3. **微信/企业微信适配**：本次只做 QQ 官方试点；后续在 Koishi 配置对应适配器并验证平台权限/消息窗口，不改变插件业务接口；切换时停用对应 DSH 插件。
4. **分布式防重放**：`BotSignatureService` nonce 缓存仍是进程内；多副本部署需 Redis/DB 共享或粘性路由。
5. **Koishi Bot 查找 API**：插件通过 `ctx.bots` 查找 Bot 后调用 `sendMessage`；需按实际安装的 Koishi 4.18.x API/适配器验证发送方法。

## 十、主动推送（第一版）

- 管理端「Bot 接入 → Bot 消息推送（主动触达）」：选择已启用 Bot、目标（已绑定单聊用户 `externalUserId` 或已启用群白名单 `externalGroupId`）并输入固定文本；
- Dream-SaaS 管理接口 `POST /api/admin/bot-push` 校验目标后，以目标 Bot 的 `secret_ref` 计算 HMAC（字段顺序 `timestamp, nonce, botId, platform, chatType, targetId, text`），调用 Koishi 内部入口 `POST /dream-saas/push`（默认 `BOT_GATEWAY_PUSH_URL=http://127.0.0.1:5140/dream-saas/push`）；
- Koishi 插件校验 300 秒时间窗与 nonce 防重放，写入 `dream_bot_outbound`：`inbound_id=NULL`、`source_key=push-<uuid>`、`reply_to_external_msg_id=NULL`；出站 worker 调平台**主动消息**（不带原 `msg_id`），复用重试/DEAD/error_code；
- 第一版只做固定文本手动推送；定时固定文本（复用 `agent_task_schedule`/调度器）与「提示词 → 搭子生成 → 推送」作为后续阶段；
- 风险：QQ 官方机器人主动消息可能需要平台额外权限/配额/审核；管理进程需能读取 `secret_ref` 环境变量（根 `.env`）；推送文本经 `formatForQQ` 转为纯文本并按 `replyChunkSize` 分段。

## 十一、定时固定文本推送

- V57 新增 `bot_push_schedule`：`schedule_id / bot_id / tenant_id / target_type / target_id / content / cron_expr / timezone / enabled / next_fire_at / last_fire_at / last_status / last_error`；`next_fire_at` 存 UTC，cron 按 `timezone`（默认 `Asia/Shanghai`）解释；
- 管理端「Bot 接入 → 定时推送（固定文本）」支持新增/更新/启停；`POST /api/admin/bot-push-schedules` 校验 Bot 启用、目标绑定/白名单、cron 与时区，并用 `com.zhu.ops.schedule.ScheduleTimes` 计算下次触发；
- 管理进程启用 `@EnableScheduling`，`AdminBotPushScheduler` 默认每 15 秒扫描到期计划（属性 `agentscope.bot.push-schedule.enabled` / `interval-millis` / `initial-delay-millis`）；
- 触发先乐观锁推进 `next_fire_at`（条件 `id + next_fire_at + enabled`），再复用 `AdminBotService.pushBot`；成功/失败写 `last_status / last_error`，失败不重试到死，推进后等下一次 cron；
- 仍然只发固定文本，不调用模型、不占对话额度；第一版管理进程单实例调度，多实例时依赖 `next_fire_at` 抢占保证只会有一个实例推进成功；
- 部署顺序：重启用户进程让 Flyway 执行 V57 建表，再重启管理进程加载新接口与调度器，Koishi 无需改动。

## 十二、推送历史与失败治理

- V58 新增 `bot_push_log`：每次手动（`MANUAL`）、定时（`SCHEDULE`）、重试（`RETRY`）调用 Koishi 推送入口都记录一行；`push_key` 关联 Koishi outbox 的 `source_key`，`status=ACCEPTED/FAILED` 表示入口是否接收并写入 outbox，`error_message` 记录入口拒绝原因；
- 管理端「推送记录（最近 100 条）」展示时间、来源、目标、文本、入口结果、pushKey、实际出站状态；支持「重试」（以当前文本重新调用推送入口，记录新的 `RETRY` 行）与「查状态」；
- Koishi 新增 `POST /dream-saas/push/status`（签名串字段 `timestamp, nonce, botId, pushKey`，300 秒窗口 + nonce 防重放），按 `push_key + bot_id` 查 `dream_bot_outbound` 返回各分段 `partNo/status/attempts/errorCode/sentAt`；
- 管理接口：`GET /api/admin/bot-push-logs`、`POST /api/admin/bot-push-logs/{id}/retry`、`GET /api/admin/bot-push-logs/{pushKey}/delivery`；
- 注意：入口 `FAILED` 重试有意义；实际出站 `DEAD` 需重新经推送入口（重试会创建新 pushKey），旧 `push_key` 状态保留可查；
- 部署顺序：重启用户进程让 Flyway 执行 V58 建表，再重启管理进程；Koishi 重启加载状态查询路由。

## 十三、搭子生成个性化推送（AGENT 模式）

- V59 给 `bot_push_schedule` 加 `mode`（`FIXED` 默认 / `AGENT`）与 `prompt`；V60 加 `actor_external_user_id`（群生成归因用户）；固定文本模式仍发 `content`，AGENT 模式存提示词，不发提示词原文；
- AGENT 模式支持 `targetType=single`（已绑定用户）和 `targetType=group`（已启用群白名单）；群生成必须选择该 Bot 的已绑定用户作为**归因用户**，群会话/群记忆走群级 principal，额度/用量归因到该归因用户；单聊归因用户自动取目标用户；
- 到点调度：先乐观推进 `next_fire_at` → `AdminBotPushGenerator` 调用用户进程已有内部入口 `POST /api/internal/bot/chat/stream`（Caller Token + Bot HMAC；`externalMsgId=schedule-<id>-<ms>`；单聊复用个人会话/记忆，群聊复用群级会话/群记忆；均走现有额度/模型链路）→ 聚合 SSE 最终文本 → 复用 `AdminBotPushLogService.pushScheduled` 调 Koishi 推送；
- 生成失败（用户进程不可用、模型错误、空回复等）写 `last_status=FAILED`、`last_error`，并记一条 `SCHEDULE` FAILED 推送流水（content 为提示词），不会发空消息；
- 配置：管理进程需能读取 `AGENTSCOPE_CALLER_TOKEN`、目标 Bot 的 `secret_ref` 与 `BOT_SAAS_BASE_URL`（默认 `http://127.0.0.1:8093`）；生成请求 180s 超时；
- 生成使用用户已有单聊会话，所以提示词会作为一条用户消息进入该会话历史、生成回复作为助手消息；推送出去的只是生成后的文本；
- 部署顺序：重启用户进程让 Flyway 执行 V59（同时它本来就是内部生成接口的提供方），再重启管理进程；Koishi 无需改动。

## 十四、群白名单默认归因用户（V61）

- V61 给 `bot_group` 加 `default_actor_external_user_id`；管理端群白名单表单可选已绑定该 Bot 的用户作为默认归因用户，保存时校验绑定存在；
- 群 AGENT 定时任务创建/更新时若未显式传 `actorExternalUserId`，后端自动回退到群默认归因用户；页面选择群后也优先带出默认值，允许管理员单条覆盖；
- 到点生成时若计划行的归因用户为空，同样回退群默认归因用户；仍为空则生成前失败并记录原因；
- 群会话/群记忆仍走群级 principal，归因用户只影响额度/用量/运行审计归属。
