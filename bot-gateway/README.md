# Dream-SaaS Bot Gateway（Koishi）

Koishi 只做**通道层与可靠投递**：QQ / 微信 / 企微协议、消息去重、outbox、失败重试、超长分段；业务身份、绑定、会话、群级 principal、记忆隔离、额度、运行记录全部留在 Dream-SaaS。

## 目录

- `koishi.example.yml`：Koishi 配置模板（QQ 官方机器人 + 本地插件）。
- `.env.example`：Caller Token、HMAC 密钥、MySQL 连接环境变量样例。
- `sql/bot_gateway.sql`：独立 MySQL schema `bot_gateway`（入站去重、出站 outbox）。
- `plugins/koishi-plugin-dream-saas/`：本地 Koishi 插件源码。

## 启动步骤

1. 建库并导入 schema：

   ```sql
   source bot-gateway/sql/bot_gateway.sql;
   ```

2. 在 Dream-SaaS 管理端「Bot 接入」登记 Bot：
   - `botId`：例如 `qq-test`
   - `channel`：`qq`
   - `tenantId`：测试租户
   - `secretRef`：例如 `BOT_QQ_TEST_SIGNING_SECRET`（只填环境变量名）
   - 启用

3. 配置环境变量（样例见 `.env.example`），确保 Koishi 进程与用户进程能读到同一个签名密钥值，但不要把密钥写进 `koishi.yml` 或仓库。

4. 复制 `.env.example` 为 `.env`，只修改 `.env`：
   - `QQ_BOT_APP_ID`：QQ 截图里的 AppID（本地 `.env` 已填 `1906808982`）；
   - `QQ_BOT_APP_SECRET`：QQ 开放平台「查看手动连接参数 / 开发设置」里的 AppSecret；
   - `AGENTSCOPE_CALLER_TOKEN`：与 Dream-SaaS 用户进程的 Caller Token 一致；
   - `BOT_QQ_TEST_SIGNING_SECRET`：随机长密钥；Dream-SaaS 用户进程也要能读到同名环境变量；
   - `BOT_GATEWAY_MYSQL_URL`：独立 `bot_gateway` schema 的连接串；
   - 其余 `QQ_BOT_TYPE/SANDBOX/PROTOCOL/INTENTS` 等都在同一个 `.env`。

   `npm start` 会先执行 `scripts/render-config.mjs`，由 `.env` 生成 `koishi.yml`（两个文件都在 gitignore 中）；**不需要手改 `koishi.yml`**。`QQ_BOT_SELF_ID` 是 QQ READY 日志里的机器人 `user.id`（不是 AppID）；单机器人可留空，插件按平台唯一绑定兜底。`botId` 取 `BOT_QQ_TEST_BOT_ID`，必须与 Dream-SaaS 管理端登记一致。

5. 安装并运行（Node 20+）：

   ```powershell
   cd bot-gateway
   npm install
   npm run build
   npm start
   ```

   `koishi.yml` 只是生成物；修改配置请改 `.env` 后重新 `npm start`。

## 插件行为

- 监听 Koishi 消息事件（`ctx.on('message')`），只处理配置中匹配的 `platform + selfId` Bot；
- 群聊 @ 过滤由 `BOT_GROUP_REQUIRE_MENTION` 控制：`true` 时必须 @机器人（`session.atSelf` 或消息元素中 @ 自身）才进入队列；当前 `.env` 设为 `false`（QQ 平台已开群全量消息权限），所有群消息都进入队列；
- 入站写入 `dream_bot_inbound`，唯一键 `(bot_id, external_msg_id)` 去重；
- 入站 worker 调 Dream-SaaS `POST /api/internal/bot/chat/stream`：Caller Token + HMAC（`X-Bot-Timestamp`/`X-Bot-Nonce`/`X-Bot-Signature`），聚合 SSE 最终文本；
- 文本按 `replyChunkSize` 分段写入 `dream_bot_outbound`，出站 worker 通过 Koishi `ctx.bots` 主动发送；
- 失败指数退避，超过 `maxAttempts` 标记 `DEAD`，状态/错误码可查。

## 边界与待验证

- 首发目标为 **QQ 官方机器人**（`@koishijs/plugin-adapter-qq`）；微信公众号/企业微信后续只替换 Koishi 适配器，插件业务逻辑不变。
- QQ 适配器依赖 Koishi 的 `@koishijs/plugin-http` 服务；如果 Bot 一直离线且日志里只有 adapter apply、没有 `connect to server: wss://...`，先确认配置中有 `'@koishijs/plugin-http': {}`（`render-config.mjs` 已默认生成）。
- 不安装官方控制台相关插件，避免 AGPL-3.0 许可证传染；核心与核心插件为 MIT。
- 需要真实 QQ 测试号/测试群验证适配器的群聊 `@` 字段、`selfId` 与 `channelId/guildId` 语义；若不同版本字段有差异，只改插件入口解析，不改 Dream-SaaS 业务接口。
- Koishi Bot 进程与 MySQL `bot_gateway` 需一起备份；多实例部署时 outbox worker 的 claim 条件已做行级竞争保护，但应按实际 Koishi 部署方式先单实例验证。
- 当前 `bot-gateway` 的部署未接入现有 Java `agent-deploy.ps1`，上线前需补独立部署脚本/Nginx 路由（如 QQ 适配器需要公网回调）。

## 主动推送（管理端 → Koishi）

- Koishi server 暴露 `POST /dream-saas/push`，请求头 `X-Bot-Timestamp`、`X-Bot-Nonce`、`X-Bot-Signature`；签名串字段顺序 `timestamp, nonce, botId, platform, chatType, targetId, text`，使用目标 Bot 的 `secret_ref` 对应环境变量做 HMAC-SHA256。
- 校验通过后写 `dream_bot_outbound`：`inbound_id=NULL`、`source_key=push-<uuid>`、`reply_to_external_msg_id=NULL`；出站 worker 以平台**主动消息**发送（不带原 `msg_id`），复用重试/分段/DEAD 状态。
- Dream-SaaS 管理进程需能读取目标 Bot 的 `secret_ref` 环境变量，并通过 `BOT_GATEWAY_PUSH_URL`（默认 `http://127.0.0.1:5140/dream-saas/push`）访问 Koishi。
- QQ 官方机器人主动消息可能需要平台额外权限/配额/审核；发送结果查看 `dream_bot_outbound.status/error_code`。
- 状态查询：`POST /dream-saas/push/status`，签名串字段顺序 `timestamp, nonce, botId, pushKey`，返回该推送批次各段 outbox 的 `partNo/status/attempts/errorCode/sentAt`；管理端「推送记录 → 查状态」调用。
