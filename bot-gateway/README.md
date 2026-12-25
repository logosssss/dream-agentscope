# Dream-SaaS Bot Gateway（Koishi）

Koishi 只做**通道层与可靠投递**：QQ / 微信 / 企微协议、消息去重、outbox、失败重试、超长分段；业务身份、绑定、会话、群级 principal、记忆隔离、额度、运行记录全部留在 Dream-SaaS。

当前已接入两个通道：

| channel（平台标识） | 适配器 | 能力 |
| --- | --- | --- |
| `qq` | `@koishijs/plugin-adapter-qq` | QQ 官方机器人私聊/群聊；支持主动推送与定时推送（受 QQ 平台权限约束） |
| `weixin-ilink` | `koishi-plugin-adapter-weixin-ilink`（微信 ClawBot / iLink） | **仅扫码账号的私聊、仅文本、只能在用户最近一条消息的上下文内回复**；不支持群聊、主动推送、定时推送 |

微信公众号（`wechat`）/企业微信（`wecom`）仍是预留通道值，尚未接入网关。

## 目录

- `koishi.example.yml`：Koishi 配置模板（QQ / 微信 ClawBot 适配器 + 本地插件）。
- `.env.example`：通道开关、Caller Token、HMAC 密钥、MySQL 连接环境变量样例。
- `sql/bot_gateway.sql`：独立 MySQL schema `bot_gateway`（入站去重、出站 outbox）。
- `plugins/koishi-plugin-dream-saas/`：本地 Koishi 插件源码。
- `scripts/render-config.mjs`：从 `.env` 渲染 `koishi.yml`（自动识别启用了哪些通道）。

## 启动步骤

1. 建库并导入 schema：

   ```sql
   source bot-gateway/sql/bot_gateway.sql;
   ```

2. 在 Dream-SaaS 管理端「Bot 接入」登记 Bot（`secretRef` 只填环境变量名，不填密钥）：
   - **微信 ClawBot**：`botId` 例如 `weixin-test`，`channel` 选 `weixin-ilink`，`secretRef` 填 `BOT_WEIXIN_SIGNING_SECRET`，启用。
   - **QQ**：`botId` 例如 `qq-test`，`channel` 选 `qq`，`secretRef` 填 `BOT_QQ_TEST_SIGNING_SECRET`，启用。

3. 复制 `.env.example` 为 `.env`，只修改 `.env`（不要提交）：
   - `WEIXIN_ILINK_ID`：微信 ClawBot 适配器实例标识（样例 `main`）；**留空即不启用微信通道**。它同时决定登录态目录 `data/adapter-weixin-ilink/<id>/`，配置后不要改。
   - `WEIXIN_ILINK_NAME`：管理端/日志显示名，默认「微信」。
   - `BOT_WEIXIN_BOT_ID`：管理端登记的 `weixin-ilink` 通道 `botId`。
   - `BOT_WEIXIN_SIGNING_SECRET`：随机长密钥；网关进程与 Dream-SaaS 用户进程都要能读到同一个值（用户进程用 `secret_ref` 同名变量校验签名）。
   - `BOT_WEIXIN_CHUNK_SIZE` / `BOT_WEIXIN_CHUNK_DELAY_MS`：微信回复分片长度（默认 1800）与分片间隔（默认 500ms）。
   - `DREAM_SAAS_BASE_URL`、`AGENTSCOPE_CALLER_TOKEN`、`BOT_GATEWAY_MYSQL_URL`：同下。
   - 需要 QQ 时，取消 `.env.example` 中 QQ 段的注释并填写 `QQ_BOT_APP_ID/QQ_BOT_APP_SECRET/BOT_QQ_TEST_BOT_ID/BOT_QQ_TEST_SIGNING_SECRET` 等；两个通道可同时启用。

   `npm start` 会先执行 `scripts/render-config.mjs`，由 `.env` 生成 `koishi.yml`（两个文件都在 gitignore 中）；**不需要手改 `koishi.yml`**。通道启用规则：填写了 `QQ_BOT_APP_ID`/`QQ_BOT_APP_SECRET` 即启用 QQ，填写了非空 `WEIXIN_ILINK_ID` 即启用微信；至少启用一个，占位值会报错提示。

4. 安装并构建（**Node >= 22.13.0**，微信适配器的要求；本机/服务器若默认 Node 版本较旧，请用 `/opt/node24/bin` 之类的新版 Node）：

   ```bash
   cd bot-gateway
   npm install
   npm run build
   ```

5. 微信 ClawBot 首次扫码登录（需要手机微信里有 **ClawBot** 入口：微信 → 我 → 设置 → 插件 → ClawBot，属灰度能力）：

   ```bash
   # 先确保网关没在运行（避免同一账号两个实例抢长轮询）
   npx weixin-ilink-login --id main --base-dir .
   ```

   - 终端会显示二维码/链接，用微信 ClawBot 扫码并按提示授权；若提示输入手机上显示的验证码，按提示输入。
   - 登录态写入 `data/adapter-weixin-ilink/<id>/state.json`（含 credential token、同步游标、私聊 `context_token`，权限 0600）。**该目录是密钥级数据**：不要提交、不要打进镜像层；升级/重启/重新部署必须保留。普通重启复用该状态，无需重新扫码。
   - 同一微信 Bot 账号不能同时跑在两个网关实例里；多账号需为每个实例配置不同的 `WEIXIN_ILINK_ID`、`botId` 与 `secretRef`（当前渲染脚本只生成一份微信适配器配置，多实例请拆进程）。

6. 启动网关：

   ```bash
   npm start
   ```

   `koishi.yml` 只是生成物；修改配置请改 `.env` 后重新 `npm start`。微信登录态过期或被平台断开时，适配器日志会提示重新扫码；此时停网关重跑第 5 步即可（游标保留在状态文件里）。

## 微信 ClawBot（weixin-ilink）通道说明

- 微信侧会话对象是**扫码绑定的 ClawBot 助手账号**（不是你的私人微信号好友/群）；普通微信群、通讯录、朋友圈不可达。
- 只能**文本**进入业务层：适配器还会上报图片/语音转写/文件/视频，但网关插件只提取文本元素，非文本消息会被忽略；本期不做多模态。
- 入站：`session.channelId = private:<userId>`，`session.messageId` 由适配器生成；网关按 `platform+selfId`（或同平台唯一绑定）匹配 Bot，写入 `dream_bot_inbound`。
- 首次绑定与原流程一致：用户通过微信公众号/微信里的 ClawBot 私聊发送「绑定 <一次性码>」；绑定后 `BotInboundService` 的单聊会话、记忆、额度归因不变。
- 出站：`dream_bot_outbound` → Koishi 适配器 `sendMessage(channel_id, content)`。适配器使用持久化的**用户最近一次消息的 `context_token`**投递；必须等用户先说话，平台决定上下文有效期与发送条数（社区观测约 15–30 分钟窗口、窗口内约 10 条，超窗/超限会失败，以实际环境为准）。因此：
  - **不做自动重发**：微信发送失败无法区分「未送达」与「已送达但响应异常」，自动重试可能导致用户收到重复消息。`weixin-ilink` 的出站首次失败即标记 `DEAD` 并记录 `error_code`；需要人工判断后让用户在微信里再发一条消息解锁上下文，重新提问即可。
  - 回复按 `BOT_WEIXIN_CHUNK_SIZE` 分片，片间停顿 `BOT_WEIXIN_CHUNK_DELAY_MS`；仍可能因为窗口内条数/长度超限而失败（尽量合并长回复，不刷屏）。
  - 适配器发送错误对上层只暴露统一文案（`微信请求 未自动重发，请先检查微信是否已收到。`），真实 `ret` 码需看网关日志。
- **不支持主动推送/定时推送**：`AdminBotService.pushBot`、`AdminBotPushScheduleService.save` 对 `weixin-ilink` 直接返回 400；管理端推送/定时表单不再列出该通道；网关 `/dream-saas/push` 与 `handlePush` 也拒绝该平台（返回 400 `CHANNEL_PUSH_UNSUPPORTED`）。QQ 的定时推送逻辑保持不变。
- **不支持群聊**：适配器不会上报群消息；管理端群白名单 `saveGroup` 对 `weixin-ilink` 返回 400；网关 `enqueue` 防御性忽略任何非私聊消息。
- 入站处理（调 Dream-SaaS 生成回复）仍沿用 `maxAttempts` 退避重试；只有出站投递改为微信不自动重发。

## 插件行为

- 监听 Koishi 消息事件（`ctx.on('message')`），只处理配置中匹配的 `platform + selfId` Bot；
- 群聊 @ 过滤由 `BOT_GROUP_REQUIRE_MENTION` 控制：`true` 时必须 @机器人（`session.atSelf` 或消息元素中 @ 自身）才进入队列；当前 `.env` 设为 `false`（QQ 平台已开群全量消息权限），所有群消息都进入队列；该逻辑对 `weixin-ilink` 不适用（无群消息）；
- 入站写入 `dream_bot_inbound`，唯一键 `(bot_id, external_msg_id)` 去重；
- 入站 worker 调 Dream-SaaS `POST /api/internal/bot/chat/stream`：Caller Token + HMAC（`X-Bot-Timestamp`/`X-Bot-Nonce`/`X-Bot-Signature`），聚合 SSE 最终文本；
- 文本经 `formatForPlainText` 去掉 Markdown 标记后，按通道分片写入 `dream_bot_outbound`（QQ 用 `BOT_REPLY_CHUNK_SIZE`，微信 ClawBot 用 `BOT_WEIXIN_CHUNK_SIZE`），出站 worker 通过 Koishi `ctx.bots` 发送；
- 失败指数退避，超过 `maxAttempts` 标记 `DEAD`，状态/错误码可查（`weixin-ilink` 出站除外：首次失败即 `DEAD`，不重发）。

## 边界与待验证

- 微信个人号/VX 外挂等非官方方案一律不接入；微信侧只走腾讯官方 ClawBot/iLink 能力，能力边界以平台为准（社区适配器 `koishi-plugin-adapter-weixin-ilink@0.1.0` 为 MIT 第三方实现，非腾讯官方维护，接口与限额可能变化）。
- 适配器依赖 Koishi 的 `@koishijs/plugin-http` 服务（`render-config.mjs` 已默认生成）；如果适配器停在等待注入，先确认该插件已加载。
- 不安装官方控制台相关插件，避免 AGPL-3.0 许可证传染；核心与核心插件为 MIT。微信登录/状态管理通过适配器 CLI 完成，不启用其可选 console 页面，避免引入 AGPL 控制台依赖。
- 需要真实 QQ 测试号/测试群验证适配器的群聊 `@` 字段、`selfId` 与 `channelId/guildId` 语义；若不同版本字段有差异，只改插件入口解析，不改 Dream-SaaS 业务接口。
- Koishi Bot 进程、MySQL `bot_gateway` 与微信登录态目录需一起备份；多实例部署时 outbox worker 的 claim 条件已做行级竞争保护，但应按实际 Koishi 部署方式先单实例验证。
- 当前 `bot-gateway` 的部署未接入现有 Java `agent-deploy.ps1`，上线前需补独立部署脚本/进程守护（微信 ClawBot 走主动出站长轮询，不需要公网回调或 Nginx 路由；QQ websocket 同理）。
- 本仓库没有 `weixin-ilink` 的真实账号自动化测试；上线前需用真实 ClawBot 扫码做一轮绑定/私聊/长回复/重启恢复/断线重连验证。

## 主动推送（管理端 → Koishi，QQ 等支持主动消息的通道）

- Koishi server 暴露 `POST /dream-saas/push`，请求头 `X-Bot-Timestamp`、`X-Bot-Nonce`、`X-Bot-Signature`；签名串字段顺序 `timestamp, nonce, botId, platform, chatType, targetId, text`，使用目标 Bot 的 `secret_ref` 对应环境变量做 HMAC-SHA256。
- 校验通过后写 `dream_bot_outbound`：`inbound_id=NULL`、`source_key=push-<uuid>`、`reply_to_external_msg_id=NULL`；出站 worker 以平台**主动消息**发送（不带原 `msg_id`），复用重试/分段/DEAD 状态。
- `weixin-ilink` 平台在该入口直接返回 400 `CHANNEL_PUSH_UNSUPPORTED`；管理端 `pushBot`/定时任务保存也会拒绝该通道。
- Dream-SaaS 管理进程需能读取目标 Bot 的 `secret_ref` 环境变量，并通过 `BOT_GATEWAY_PUSH_URL`（默认 `http://127.0.0.1:5140/dream-saas/push`）访问 Koishi。
- QQ 官方机器人主动消息可能需要平台额外权限/配额/审核；发送结果查看 `dream_bot_outbound.status/error_code`。
- 状态查询：`POST /dream-saas/push/status`，签名串字段顺序 `timestamp, nonce, botId, pushKey`，返回该推送批次各段 outbox 的 `partNo/status/attempts/errorCode/sentAt`；管理端「推送记录 → 查状态」调用。
