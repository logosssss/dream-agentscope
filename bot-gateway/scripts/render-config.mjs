import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const envFile = path.join(root, '.env')

if (!fs.existsSync(envFile)) {
  console.error('缺少 bot-gateway/.env：请先复制 .env.example 并填写。')
  process.exit(1)
}

const env = {}
for (const rawLine of fs.readFileSync(envFile, 'utf8').split(/\r?\n/)) {
  const line = rawLine.trim()
  if (!line || line.startsWith('#')) continue
  const index = line.indexOf('=')
  if (index <= 0) continue
  const key = line.slice(0, index).trim()
  let value = line.slice(index + 1).trim()
  if ((value.startsWith("'") && value.endsWith("'"))
    || (value.startsWith('"') && value.endsWith('"'))) {
    value = value.slice(1, -1)
  }
  env[key] = value
}

function fail(message) {
  console.error(message)
  process.exit(1)
}

function usable(value) {
  return Boolean(value) && !value.startsWith('<') && !value.includes('replace_')
}

function required(key) {
  const value = env[key]
  if (!usable(value)) {
    fail(`请先在 bot-gateway/.env 填写 ${key}`)
  }
  return value
}

function optional(key, fallback = '') {
  return env[key] ?? fallback
}

function numberEnv(key, fallback) {
  const raw = optional(key, String(fallback)).trim()
  const value = Number(raw)
  if (!Number.isFinite(value) || value < 0) {
    fail(`${key} 必须是非负数字`)
  }
  return value
}

// 通道开关：QQ 由 AppID/AppSecret 是否填写决定；微信 ClawBot 由 WEIXIN_ILINK_ID 是否填写决定。
// 两个通道可以同时启用；至少启用一个。
const qqEnabled = usable(env.QQ_BOT_APP_ID) || usable(env.QQ_BOT_APP_SECRET)
const weixinId = String(env.WEIXIN_ILINK_ID ?? '').trim()
const weixinEnabled = Boolean(weixinId)

if (!qqEnabled && !weixinEnabled) {
  fail('至少启用一个通道：填写 QQ_BOT_APP_ID/QQ_BOT_APP_SECRET，或填写 WEIXIN_ILINK_ID')
}

// 被插件/用户进程在运行时读取的变量也必须先去掉占位值，否则 Koishi 能启动但调用会 401/连库失败。
required('AGENTSCOPE_CALLER_TOKEN')
required('BOT_GATEWAY_MYSQL_URL')
required('DREAM_SAAS_BASE_URL')

if (qqEnabled) {
  required('QQ_BOT_APP_ID')
  required('QQ_BOT_APP_SECRET')
  required('BOT_QQ_TEST_BOT_ID')
  required('BOT_QQ_TEST_SIGNING_SECRET')
}

if (weixinEnabled) {
  if (!/^[a-zA-Z0-9_-]{1,64}$/.test(weixinId)) {
    fail('WEIXIN_ILINK_ID 只允许字母数字下划线连字符，1-64 位；它同时决定登录状态目录，登记后不要改')
  }
  required('BOT_WEIXIN_BOT_ID')
  required('BOT_WEIXIN_SIGNING_SECRET')
}

// 同时兼容带有引号/换行等特殊字符的微信实例名。
const weixinName = optional('WEIXIN_ILINK_NAME', '微信').trim() || '微信'

function quote(value) {
  return `'${String(value).replace(/\\/g, '\\\\').replace(/'/g, "''")}'`
}

const adapterBlocks = []

if (qqEnabled) {
  adapterBlocks.push(`  # QQ 官方机器人适配器（私聊/群聊）。不需要 QQ 时清空 QQ_BOT_APP_ID 与 QQ_BOT_APP_SECRET。
  '@koishijs/plugin-adapter-qq':
    id: ${quote(required('QQ_BOT_APP_ID'))}
    secret: ${quote(required('QQ_BOT_APP_SECRET'))}
    type: ${optional('QQ_BOT_TYPE', 'private').trim()}
    sandbox: ${optional('QQ_BOT_SANDBOX', 'false').trim()}
    protocol: ${optional('QQ_BOT_PROTOCOL', 'websocket').trim()}
    intents: ${Number(optional('QQ_BOT_INTENTS', '184549376'))}
`)
}

if (weixinEnabled) {
  adapterBlocks.push(`  # 微信 ClawBot（iLink）适配器：仅扫码登录账号的私聊，无群聊、无主动推送。
  # 首次登录：停止网关后运行 npx weixin-ilink-login --id ${weixinId} --base-dir .
  # 登录态（含私聊上下文）保存在 data/adapter-weixin-ilink/${weixinId}/state.json，请持久化并限制访问权限。
  'adapter-weixin-ilink:${weixinId}':
    id: ${quote(weixinId)}
    name: ${quote(weixinName)}
`)
}

const botBlocks = []
if (qqEnabled) {
  botBlocks.push(`      - platform: qq
        selfId: ${quote(optional('QQ_BOT_SELF_ID', ''))}
        botId: ${quote(required('BOT_QQ_TEST_BOT_ID'))}
        secretRef: BOT_QQ_TEST_SIGNING_SECRET`)
}
if (weixinEnabled) {
  botBlocks.push(`      - platform: weixin-ilink
        # selfId 由适配器登录后从微信账号 ID 自动获取；单机器人留空即可。
        selfId: ''
        botId: ${quote(required('BOT_WEIXIN_BOT_ID'))}
        secretRef: BOT_WEIXIN_SIGNING_SECRET`)
}

const yaml = `# 由 scripts/render-config.mjs 从 .env 生成；不要手改；修改 .env 后运行 npm start。
port: ${Number(optional('KOISHI_PORT', '5140'))}
plugins:
  # 通道适配器依赖 Koishi 的 HTTP 服务；不加载它时适配器会停在等待注入，不会建立连接。
  '@koishijs/plugin-http': {}

${adapterBlocks.join('\n')}
  'koishi-plugin-dream-saas':
    baseUrl: ${quote(required('DREAM_SAAS_BASE_URL'))}
    callerTokenRef: AGENTSCOPE_CALLER_TOKEN
    mysqlUrlEnv: BOT_GATEWAY_MYSQL_URL
    pollIntervalMs: ${numberEnv('BOT_POLL_INTERVAL_MS', 1500)}
    maxAttempts: ${numberEnv('BOT_MAX_ATTEMPTS', 5)}
    baseBackoffMs: ${numberEnv('BOT_BASE_BACKOFF_MS', 2000)}
    httpTimeoutMs: ${numberEnv('BOT_HTTP_TIMEOUT_MS', 180000)}
    replyChunkSize: ${numberEnv('BOT_REPLY_CHUNK_SIZE', 1500)}
    weixinChunkSize: ${numberEnv('BOT_WEIXIN_CHUNK_SIZE', 1800)}
    weixinChunkDelayMs: ${numberEnv('BOT_WEIXIN_CHUNK_DELAY_MS', 500)}
    groupRequireMention: ${optional('BOT_GROUP_REQUIRE_MENTION', 'true').trim()}
    bots:
${botBlocks.join('\n')}
`

fs.writeFileSync(path.join(root, 'koishi.yml'), yaml, 'utf8')
console.log(`已生成 bot-gateway/koishi.yml（由 .env 渲染；通道：${[qqEnabled ? 'qq' : '', weixinEnabled ? `weixin-ilink(${weixinId})` : ''].filter(Boolean).join(' + ')}）`)
