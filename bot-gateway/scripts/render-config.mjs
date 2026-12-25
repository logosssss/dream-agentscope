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

function required(key) {
  const value = env[key]
  if (!value || value.startsWith('<') || value.includes('replace_')) {
    console.error(`请先在 bot-gateway/.env 填写 ${key}`)
    process.exit(1)
  }
  return value
}

function optional(key, fallback = '') {
  return env[key] ?? fallback
}

// 被插件/用户进程在运行时读取的变量也必须先去掉占位值，否则 Koishi 能启动但调用会 401/连库失败。
for (const key of ['AGENTSCOPE_CALLER_TOKEN', 'BOT_QQ_TEST_SIGNING_SECRET', 'BOT_GATEWAY_MYSQL_URL']) {
  required(key)
}

function quote(value) {
  return `'${String(value).replace(/\\/g, '\\\\').replace(/'/g, "''")}'`
}

const yaml = `# 由 scripts/render-config.mjs 从 .env 生成；不要手改；修改 .env 后运行 npm start。
port: ${Number(optional('KOISHI_PORT', '5140'))}
plugins:
  # 通道适配器依赖 Koishi 的 HTTP 服务；不加载它时 QQBot 会停在等待注入，不会建立连接。
  '@koishijs/plugin-http': {}

  '@koishijs/plugin-adapter-qq':
    id: ${quote(required('QQ_BOT_APP_ID'))}
    secret: ${quote(required('QQ_BOT_APP_SECRET'))}
    type: ${optional('QQ_BOT_TYPE', 'private').trim()}
    sandbox: ${optional('QQ_BOT_SANDBOX', 'false').trim()}
    protocol: ${optional('QQ_BOT_PROTOCOL', 'websocket').trim()}
    intents: ${Number(optional('QQ_BOT_INTENTS', '184549376'))}

  'koishi-plugin-dream-saas':
    baseUrl: ${quote(required('DREAM_SAAS_BASE_URL'))}
    callerTokenRef: AGENTSCOPE_CALLER_TOKEN
    mysqlUrlEnv: BOT_GATEWAY_MYSQL_URL
    pollIntervalMs: ${Number(optional('BOT_POLL_INTERVAL_MS', '1500'))}
    maxAttempts: ${Number(optional('BOT_MAX_ATTEMPTS', '5'))}
    baseBackoffMs: ${Number(optional('BOT_BASE_BACKOFF_MS', '2000'))}
    httpTimeoutMs: ${Number(optional('BOT_HTTP_TIMEOUT_MS', '180000'))}
    replyChunkSize: ${Number(optional('BOT_REPLY_CHUNK_SIZE', '1500'))}
    groupRequireMention: ${optional('BOT_GROUP_REQUIRE_MENTION', 'true').trim()}
    bots:
      - platform: qq
        selfId: ${quote(optional('QQ_BOT_SELF_ID', ''))}
        botId: ${quote(required('BOT_QQ_TEST_BOT_ID'))}
        secretRef: BOT_QQ_TEST_SIGNING_SECRET
`

fs.writeFileSync(path.join(root, 'koishi.yml'), yaml, 'utf8')
console.log('已生成 bot-gateway/koishi.yml（由 .env 渲染）')
