import { Context, Schema } from 'koishi'
import { createHmac, randomUUID, timingSafeEqual } from 'node:crypto'
import { createPool, Pool } from 'mysql2/promise'

export const name = 'dream-saas'

/** 微信 ClawBot（iLink）适配器的 Koishi platform 标识。 */
const WEIXIN_ILINK = 'weixin-ilink'

export interface BotBinding {
  platform: string
  selfId?: string
  botId: string
  secretRef: string
}

export interface Config {
  baseUrl: string
  callerTokenRef: string
  mysqlUrlEnv: string
  bots: BotBinding[]
  pollIntervalMs: number
  maxAttempts: number
  baseBackoffMs: number
  httpTimeoutMs: number
  replyChunkSize: number
  weixinChunkSize: number
  weixinChunkDelayMs: number
  groupRequireMention: boolean
}

export const Config: Schema<Config> = Schema.object({
  baseUrl: Schema.string().default('http://127.0.0.1:8093'),
  callerTokenRef: Schema.string().default('AGENTSCOPE_CALLER_TOKEN'),
  mysqlUrlEnv: Schema.string().default('BOT_GATEWAY_MYSQL_URL'),
  bots: Schema.array(Schema.object({
    platform: Schema.string().default('qq'),
    selfId: Schema.string().default(''),
    botId: Schema.string().required(),
    secretRef: Schema.string().required(),
  })).default([]),
  pollIntervalMs: Schema.number().default(1500),
  maxAttempts: Schema.number().default(5),
  baseBackoffMs: Schema.number().default(2000),
  httpTimeoutMs: Schema.number().default(180000),
  replyChunkSize: Schema.number().default(1500),
  weixinChunkSize: Schema.number().default(1800),
  weixinChunkDelayMs: Schema.number().default(500),
  groupRequireMention: Schema.boolean().default(true),
})

type InboundRow = {
  id: number
  bot_id: string
  platform: string
  self_id: string
  external_msg_id: string
  external_user_id: string
  external_chat_id: string
  chat_type: string
  mentioned: number
  content: string
  attempts: number
}

type OutboundRow = {
  id: number
  inbound_id: number | null
  source_key: string | null
  bot_id: string
  platform: string
  self_id: string
  channel_id: string
  chat_type: string
  reply_to_external_msg_id: string | null
  part_no: number
  content: string
  attempts: number
}

export function apply(ctx: Context, config: Config) {
  const logger = ctx.logger('dream-saas')
  const pool: Pool = createPool(envValue(config.mysqlUrlEnv))
  const bindingList = config.bots || []
  const bindingMap = new Map<string, BotBinding>()
  for (const binding of bindingList) {
    if (binding.selfId) {
      bindingMap.set(`${binding.platform}\u0000${binding.selfId}`, binding)
    }
  }
  let inboundBusy = false
  let outboundBusy = false
  const seenPushNonces = new Map<string, number>()

  ctx.on('message', (session: any) => {
    void enqueue(session).catch((error) => logger.warn('enqueue failed', errorMessage(error)))
  })

  // Dream-SaaS 管理端主动推送入口：写 outbox，由出站 worker 调平台主动消息。
  const server = (ctx as any).server
  if (server && typeof server.post === 'function') {
    server.post('/dream-saas/push', async (koaCtx: any) => {
      try {
        const result = await handlePush(koaCtx.request?.body || {}, koaCtx.headers || {})
        koaCtx.status = 202
        koaCtx.body = result
      } catch (error) {
        const anyError = error as any
        koaCtx.status = Number(anyError?.status) || 500
        koaCtx.body = {
          ok: false,
          code: anyError?.code || 'PUSH_FAILED',
          message: errorMessage(error),
        }
      }
    })
    server.post('/dream-saas/push/status', async (koaCtx: any) => {
      try {
        const result = await handlePushStatus(koaCtx.request?.body || {}, koaCtx.headers || {})
        koaCtx.status = 200
        koaCtx.body = result
      } catch (error) {
        const anyError = error as any
        koaCtx.status = Number(anyError?.status) || 500
        koaCtx.body = {
          ok: false,
          code: anyError?.code || 'PUSH_STATUS_FAILED',
          message: errorMessage(error),
        }
      }
    })
  } else {
    logger.warn('Koishi server is unavailable; /dream-saas/push is not registered')
  }

  const inboundTimer = setInterval(() => void pollInbound(), Math.max(250, config.pollIntervalMs))
  const outboundTimer = setInterval(() => void pollOutbound(), Math.max(250, config.pollIntervalMs))
  ctx.on('dispose', () => {
    clearInterval(inboundTimer)
    clearInterval(outboundTimer)
    void pool.end().catch(() => undefined)
  })

  async function enqueue(session: any): Promise<void> {
    const platform = String(session.platform || '')
    const selfId = String(session.selfId || '')
    let binding = bindingMap.get(`${platform}\u0000${selfId}`)
    if (!binding) {
      // QQ 的 session.selfId 是机器人用户 openid（READY.user.id），不是 AppID。
      // 未显式配置 selfId 时，允许同平台唯一绑定兜底；多机器人同平台时必须填 selfId。
      const candidates = bindingList.filter((item) => item.platform === platform)
      if (candidates.length === 1) {
        binding = candidates[0]
      }
    }
    if (!binding) {
      logger.debug(`message ignored: no binding for ${platform}:${selfId}`)
      return
    }
    const isGroup = !session.isDirect
    // 微信 ClawBot 只支持与绑定账号的私聊；任何群消息都不进入业务层。
    if (isGroup && platform === WEIXIN_ILINK) {
      logger.debug('weixin-ilink group message ignored')
      return
    }
    const mentioned = isMentioned(session)
    if (isGroup && config.groupRequireMention && !mentioned) {
      return
    }
    const text = messageText(session)
    const externalMsgId = String(session.messageId || '')
    const externalUserId = String(session.userId || '')
    // QQ 官方群事件字段是 d.group_openid；适配器目前用 d.group_id 填 session.channelId，
    // 但发送群消息路径 /v2/groups/{group_openid}/messages 必须使用 group_openid，
    // 否则会报 msg_id 无效或越权（40034024）。群聊优先取原始事件中的 group_openid。
    const raw = session.event?._data?.d || {}
    const externalChatId = String(
      isGroup
        ? (raw.group_openid || session.channelId || '')
        : (session.channelId || ''),
    )
    if (isGroup) {
      logger.debug(`group ids: group_openid=${raw.group_openid} group_id=${raw.group_id} `
        + `channelId=${session.channelId}`)
    }
    if (!text || !externalMsgId || !externalUserId || !externalChatId) {
      return
    }
    await pool.execute(
      'INSERT IGNORE INTO dream_bot_inbound '
        + '(bot_id, platform, self_id, external_msg_id, external_user_id, external_chat_id, '
        + 'chat_type, mentioned, content, status, attempts) '
        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0)",
      [
        binding.botId, platform, selfId, externalMsgId, externalUserId, externalChatId,
        isGroup ? 'group' : 'single', mentioned ? 1 : 0, text,
      ],
    )
  }

  async function pollInbound(): Promise<void> {
    if (inboundBusy) {
      return
    }
    inboundBusy = true
    try {
      const [rawRows] = await pool.query(
        "SELECT id, bot_id, platform, self_id, external_msg_id, external_user_id, external_chat_id, "
          + 'chat_type, mentioned, content, attempts FROM dream_bot_inbound '
          + "WHERE status = 'PENDING' AND (next_attempt_at IS NULL OR next_attempt_at <= UTC_TIMESTAMP(3)) "
          + 'ORDER BY id LIMIT 10',
      )
      const rows = rawRows as InboundRow[]
      for (const row of rows) {
        const [claimed] = await pool.execute<any>(
          "UPDATE dream_bot_inbound SET status = 'PROCESSING', attempts = attempts + 1 "
            + "WHERE id = ? AND status = 'PENDING'",
          [row.id],
        )
        if (!claimed?.affectedRows) {
          continue
        }
        try {
          const binding = bindingMap.get(`${row.platform}\u0000${row.self_id}`)
            || bindingList.find((item) => item.botId === row.bot_id)
          if (!binding) {
            throw new Error('BOT_NOT_CONFIGURED')
          }
          const reply = await callDreamSaas(binding, row)
          const chunks = splitText(formatForPlainText(reply).trim(), chunkSizeFor(row.platform))
          if (chunks.length === 0) {
            throw new Error('EMPTY_REPLY')
          }
          for (let i = 0; i < chunks.length; i++) {
            await pool.execute(
              'INSERT IGNORE INTO dream_bot_outbound '
                + '(inbound_id, bot_id, platform, self_id, channel_id, chat_type, reply_to_external_msg_id, '
                + "part_no, content, status, attempts) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', 0)",
              [
                row.id, row.bot_id, row.platform, row.self_id, row.external_chat_id,
                row.chat_type, row.external_msg_id, i + 1, chunks[i],
              ],
            )
          }
          await pool.execute(
            "UPDATE dream_bot_inbound SET status = 'DONE', error_code = NULL WHERE id = ?", [row.id],
          )
        } catch (error) {
          const attempts = Number(row.attempts || 0) + 1
          const code = errorCode(error)
          if (attempts >= Math.max(1, config.maxAttempts)) {
            await pool.execute(
              "UPDATE dream_bot_inbound SET status = 'DEAD', error_code = ? WHERE id = ?",
              [code, row.id],
            )
          } else {
            await pool.execute(
              "UPDATE dream_bot_inbound SET status = 'PENDING', next_attempt_at = ?, error_code = ? "
                + 'WHERE id = ?',
              [sqlUtc(Date.now() + backoffMs(attempts)), code, row.id],
            )
          }
          logger.warn(`inbound id=${row.id} attempt=${attempts} failed: ${errorDetail(error)}`)
        }
      }
    } catch (error) {
      logger.warn('inbound poll failed', errorMessage(error))
    } finally {
      inboundBusy = false
    }
  }

  async function pollOutbound(): Promise<void> {
    if (outboundBusy) {
      return
    }
    outboundBusy = true
    try {
      const [rawRows] = await pool.query(
        'SELECT id, inbound_id, source_key, bot_id, platform, self_id, channel_id, chat_type, reply_to_external_msg_id, '
          + 'part_no, content, attempts FROM dream_bot_outbound '
          + "WHERE status = 'PENDING' AND (next_attempt_at IS NULL OR next_attempt_at <= UTC_TIMESTAMP(3)) "
          + 'ORDER BY COALESCE(inbound_id, 0), source_key, part_no LIMIT 10',
      )
      const rows = rawRows as OutboundRow[]
      for (const row of rows) {
        const [claimed] = await pool.execute<any>(
          "UPDATE dream_bot_outbound SET status = 'PROCESSING', attempts = attempts + 1 "
            + "WHERE id = ? AND status = 'PENDING'",
          [row.id],
        )
        if (!claimed?.affectedRows) {
          continue
        }
        try {
          const bot = findKoishiBot(ctx, row.platform, row.self_id)
          if (!bot || typeof bot.sendMessage !== 'function') {
            throw new Error('KOISHI_BOT_NOT_FOUND')
          }
          // QQ 官方机器人 C2C/群消息需要使用原消息 msg_id 做被动回复；
          // Koishi MessageEncoder 会从 options.session 读取 messageId/timestamp/isDirect/channelId。
          // 必须是真正的 Session 实例：MessageEncoder 会调用 options.session.transform()；
          // 仅传普通对象会出现 session.transform is not a function。
          const sessionEvent: any = {
            type: 'message',
            platform: row.platform,
            selfId: row.self_id,
            timestamp: Date.now(),
            channel: { id: row.channel_id },
          }
          if (row.reply_to_external_msg_id) {
            sessionEvent.message = { id: row.reply_to_external_msg_id }
          }
          const replySession: any = bot.session(sessionEvent)
          replySession.isDirect = (row.chat_type || 'single') === 'single'
          await bot.sendMessage(row.channel_id, row.content, null, { session: replySession })
          await pool.execute(
            "UPDATE dream_bot_outbound SET status = 'SENT', sent_at = UTC_TIMESTAMP(3), error_code = NULL "
              + 'WHERE id = ?',
            [row.id],
          )
          // 微信 ClawBot 有发送频率与上下文窗口限制：分片之间稍作停顿，降低触发限流的概率。
          if (row.platform === WEIXIN_ILINK && config.weixinChunkDelayMs > 0) {
            await sleep(config.weixinChunkDelayMs)
          }
        } catch (error) {
          const attempts = Number(row.attempts || 0) + 1
          const code = errorCode(error)
          // 微信 ClawBot 的发送失败无法区分「未送达」与「已送达但响应异常」，
          // 自动重发可能导致用户收到重复消息，因此首次失败即标记 DEAD，由人工判断。
          const noRetry = row.platform === WEIXIN_ILINK
          if (noRetry || attempts >= Math.max(1, config.maxAttempts)) {
            await pool.execute(
              "UPDATE dream_bot_outbound SET status = 'DEAD', error_code = ? WHERE id = ?",
              [code, row.id],
            )
          } else {
            await pool.execute(
              "UPDATE dream_bot_outbound SET status = 'PENDING', next_attempt_at = ?, error_code = ? "
                + 'WHERE id = ?',
              [sqlUtc(Date.now() + backoffMs(attempts)), code, row.id],
            )
          }
          logger.warn(`outbound id=${row.id} attempt=${attempts} failed: ${errorDetail(error)}`)
        }
      }
    } catch (error) {
      logger.warn('outbound poll failed', errorMessage(error))
    } finally {
      outboundBusy = false
    }
  }

  /**
   * 管理端主动推送：校验 HMAC 后写 outbox。
   * 签名串字段顺序固定为 timestamp, nonce, botId, platform, chatType, targetId, text。
   */
  async function handlePush(body: any, headers: any): Promise<{ ok: boolean; pushKey: string; parts: number }> {
    const botId = String(body?.botId ?? '').trim()
    const platform = String(body?.platform ?? '').trim()
    const chatType = String(body?.chatType ?? '').trim().toLowerCase()
    const targetId = String(body?.targetId ?? '').trim()
    const text = String(body?.text ?? '')
    if (!botId || !platform || !['single', 'group'].includes(chatType) || !targetId || !text.trim()) {
      throw pushError(400, 'BAD_PUSH_REQUEST')
    }
    const binding = bindingList.find((item) => item.botId === botId)
    if (!binding || binding.platform !== platform) {
      throw pushError(404, 'BOT_NOT_CONFIGURED')
    }
    // ClawBot 只能在用户最近一条消息的回复上下文里发言，不能承诺主动/定时推送。
    if (binding.platform === WEIXIN_ILINK) {
      throw pushError(400, 'CHANNEL_PUSH_UNSUPPORTED')
    }
    const timestamp = String(headerValue(headers, 'x-bot-timestamp') ?? '')
    const nonce = String(headerValue(headers, 'x-bot-nonce') ?? '')
    const signature = String(headerValue(headers, 'x-bot-signature') ?? '')
    const nowSeconds = Math.floor(Date.now() / 1000)
    const parsedTimestamp = Number(timestamp)
    if (!timestamp || !Number.isFinite(parsedTimestamp) || Math.abs(nowSeconds - parsedTimestamp) > 300) {
      throw pushError(401, 'PUSH_TIMESTAMP_INVALID')
    }
    if (!nonce || nonce.length > 128) {
      throw pushError(401, 'PUSH_NONCE_INVALID')
    }
    const secret = envValue(binding.secretRef)
    const canonical = [timestamp, nonce, botId, platform, chatType, targetId, text].join('\n')
    const expected = createHmac('sha256', secret).update(canonical).digest()
    let supplied: Buffer
    try {
      supplied = Buffer.from(signature, 'hex')
    } catch {
      throw pushError(401, 'PUSH_SIGNATURE_INVALID')
    }
    if (supplied.length !== expected.length || !timingSafeEqual(supplied, expected)) {
      throw pushError(401, 'PUSH_SIGNATURE_INVALID')
    }
    pruneNonces(Date.now())
    const nonceKey = `push|${botId}|${nonce}`
    if (seenPushNonces.has(nonceKey)) {
      throw pushError(401, 'PUSH_NONCE_REPLAYED')
    }
    seenPushNonces.set(nonceKey, Date.now() + 300_000)
    const koishiBot = binding.selfId
      ? findKoishiBot(ctx, platform, binding.selfId)
      : findKoishiBotByPlatform(ctx, platform)
    if (!koishiBot) {
      throw pushError(503, 'KOISHI_BOT_NOT_FOUND')
    }
    const chunks = splitText(formatForPlainText(text).trim(), chunkSizeFor(platform))
    if (chunks.length === 0) {
      throw pushError(400, 'EMPTY_PUSH_TEXT')
    }
    const pushKey = `push-${randomUUID()}`
    for (let i = 0; i < chunks.length; i++) {
      await pool.execute(
        'INSERT IGNORE INTO dream_bot_outbound '
          + '(inbound_id, source_key, bot_id, platform, self_id, channel_id, chat_type, '
          + "reply_to_external_msg_id, part_no, content, status, attempts) "
          + "VALUES (NULL, ?, ?, ?, ?, ?, ?, NULL, ?, ?, 'PENDING', 0)",
        [
          pushKey, botId, platform, koishiBot.selfId, targetId,
          chatType, i + 1, chunks[i],
        ],
      )
    }
    return { ok: true, pushKey, parts: chunks.length }
  }

  /** 管理端按 pushKey 查询主动推送在 outbox 的实际出站状态；签名串字段：timestamp, nonce, botId, pushKey。 */
  async function handlePushStatus(body: any, headers: any): Promise<{ ok: boolean; pushKey: string; parts: any[] }> {
    const botId = String(body?.botId ?? '').trim()
    const pushKey = String(body?.pushKey ?? '').trim()
    if (!botId || !pushKey) {
      throw pushError(400, 'BAD_PUSH_STATUS_REQUEST')
    }
    const binding = bindingList.find((item) => item.botId === botId)
    if (!binding) {
      throw pushError(404, 'BOT_NOT_CONFIGURED')
    }
    const timestamp = String(headerValue(headers, 'x-bot-timestamp') ?? '')
    const nonce = String(headerValue(headers, 'x-bot-nonce') ?? '')
    const signature = String(headerValue(headers, 'x-bot-signature') ?? '')
    const nowSeconds = Math.floor(Date.now() / 1000)
    const parsedTimestamp = Number(timestamp)
    if (!timestamp || !Number.isFinite(parsedTimestamp) || Math.abs(nowSeconds - parsedTimestamp) > 300) {
      throw pushError(401, 'PUSH_TIMESTAMP_INVALID')
    }
    if (!nonce || nonce.length > 128) {
      throw pushError(401, 'PUSH_NONCE_INVALID')
    }
    const secret = envValue(binding.secretRef)
    const canonical = [timestamp, nonce, botId, pushKey].join('\n')
    const expected = createHmac('sha256', secret).update(canonical).digest()
    let supplied: Buffer
    try {
      supplied = Buffer.from(signature, 'hex')
    } catch {
      throw pushError(401, 'PUSH_SIGNATURE_INVALID')
    }
    if (supplied.length !== expected.length || !timingSafeEqual(supplied, expected)) {
      throw pushError(401, 'PUSH_SIGNATURE_INVALID')
    }
    pruneNonces(Date.now())
    const nonceKey = `status|${botId}|${nonce}`
    if (seenPushNonces.has(nonceKey)) {
      throw pushError(401, 'PUSH_NONCE_REPLAYED')
    }
    seenPushNonces.set(nonceKey, Date.now() + 300_000)
    const [rawRows] = await pool.query(
      'SELECT part_no, status, attempts, error_code, '
        + "DATE_FORMAT(sent_at, '%Y-%m-%dT%H:%i:%s.%fZ') AS sent_at "
        + 'FROM dream_bot_outbound WHERE source_key = ? AND bot_id = ? ORDER BY part_no',
      [pushKey, botId],
    )
    const parts = (Array.isArray(rawRows) ? rawRows : []).map((row: any) => ({
      partNo: Number(row.part_no),
      status: String(row.status || ''),
      attempts: Number(row.attempts || 0),
      errorCode: row.error_code ?? null,
      sentAt: row.sent_at ?? null,
    }))
    return { ok: true, pushKey, parts }
  }

  function pruneNonces(now: number): void {
    if (seenPushNonces.size > 1000) {
      for (const [key, expiry] of seenPushNonces) {
        if (expiry < now) {
          seenPushNonces.delete(key)
        }
      }
    }
  }

  async function callDreamSaas(binding: BotBinding, row: InboundRow): Promise<string> {
    const secret = envValue(binding.secretRef)
    const callerToken = envValue(config.callerTokenRef)
    const body = JSON.stringify({
      botId: binding.botId,
      channel: binding.platform,
      externalMsgId: row.external_msg_id,
      externalUserId: row.external_user_id,
      externalChatId: row.external_chat_id,
      chatType: row.chat_type,
      mentioned: Boolean(row.mentioned),
      text: row.content,
    })
    const timestamp = Math.floor(Date.now() / 1000).toString()
    const nonce = randomUUID()
    const signature = sign(secret, timestamp, nonce, body)
    const response = await fetch(`${config.baseUrl.replace(/\/+$/, '')}/api/internal/bot/chat/stream`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json; charset=utf-8',
        'Accept': 'text/event-stream',
        'X-Caller-Token': callerToken,
        'X-Request-Id': `bot-${randomUUID()}`,
        'X-Bot-Timestamp': timestamp,
        'X-Bot-Nonce': nonce,
        'X-Bot-Signature': signature,
      },
      body,
      signal: AbortSignal.timeout(config.httpTimeoutMs),
    })
    const raw = await response.text()
    if (!response.ok) {
      throw new Error(`HTTP_${response.status}`)
    }
    return aggregateSse(raw)
  }

  function backoffMs(attempts: number): number {
    return Math.min(Math.max(1, config.baseBackoffMs) * 2 ** Math.min(attempts - 1, 10), 60000)
  }

  function chunkSizeFor(platform: string): number {
    return platform === WEIXIN_ILINK
      ? Math.max(1, Math.trunc(config.weixinChunkSize || 1800))
      : Math.max(1, Math.trunc(config.replyChunkSize || 1500))
  }

  function sleep(ms: number): Promise<void> {
    return new Promise((resolve) => setTimeout(resolve, ms))
  }

  function sign(secret: string, timestamp: string, nonce: string, body: string): string {
    return createHmac('sha256', secret).update(`${timestamp}\n${nonce}\n${body}`).digest('hex')
  }
}

function pushError(status: number, code: string): Error & { status: number; code: string } {
  const error = new Error(code) as Error & { status: number; code: string }
  error.status = status
  error.code = code
  return error
}

function headerValue(headers: any, name: string): string | undefined {
  if (!headers) {
    return undefined
  }
  if (typeof headers.get === 'function') {
    return headers.get(name) ?? undefined
  }
  const key = Object.keys(headers).find((item) => item.toLowerCase() === name.toLowerCase())
  if (!key) {
    return undefined
  }
  const value = headers[key]
  return Array.isArray(value) ? value[0] : value == null ? undefined : String(value)
}

function envValue(ref: string): string {
  const value = process.env[ref]
  if (!value || !value.trim()) {
    throw new Error(`environment variable is missing: ${ref}`)
  }
  return value.trim()
}

function isMentioned(session: any): boolean {
  if (session?.atSelf === true) {
    return true
  }
  const selfId = String(session?.selfId || '')
  const elements = Array.isArray(session?.elements) ? session.elements : []
  return elements.some((element: any) => element?.type === 'at'
    && String(element?.attrs?.id ?? element?.attrs?.qq ?? '') === selfId)
}

function messageText(session: any): string {
  const elements = Array.isArray(session?.elements) ? session.elements : []
  if (elements.length > 0) {
    return elements.filter((element: any) => element?.type === 'text')
      .map((element: any) => String(element?.attrs?.content ?? ''))
      .join('')
      .trim()
  }
  return String(session?.content ?? '').trim()
}

export function aggregateSse(raw: string): string {
  let delta = ''
  let result: string | null = null
  let errorCode: string | null = null
  for (const rawLine of raw.split(/\r?\n/)) {
    const line = rawLine.trim()
    if (!line.startsWith('data:')) {
      continue
    }
    const payload = line.substring(5).trim()
    if (!payload) {
      continue
    }
    try {
      const event = JSON.parse(payload)
      if (event.type === 'text_block_delta') {
        delta += String(event.text ?? '')
      } else if (event.type === 'agent_result') {
        result = String(event.text ?? '')
      } else if (event.type === 'error') {
        errorCode = String(event.text ?? '')
      }
    } catch {
      // 非 JSON 的 data 行不参与聚合
    }
  }
  const text = result !== null ? result : delta
  if (!text.trim() && errorCode) {
    throw new Error(`AGENT_${errorCode}`)
  }
  return text
}

export function splitText(text: string, size: number): string[] {
  if (!text) {
    return []
  }
  const limit = Math.max(1, Math.trunc(size))
  const chunks: string[] = []
  let start = 0
  while (start < text.length) {
    let end = Math.min(text.length, start + limit)
    if (end < text.length && end > start + 1 && /[\uD800-\uDBFF]/.test(text.charAt(end - 1))) {
      end--
    }
    chunks.push(text.slice(start, end))
    start = end
  }
  return chunks
}

/** 普通文本消息不渲染 Markdown；发送前转成干净纯文本，避免 ** / ### / 链接语法直接露出来。 */
export function formatForPlainText(input: string): string {
  if (!input) {
    return ''
  }
  let text = input.replace(/\r\n/g, '\n')
  // 代码块：去围栏和语言标记，保留内容
  text = text.replace(/```[^\n]*\n?([\s\S]*?)```/g, '$1')
  // 行内代码
  text = text.replace(/`([^`\n]+)`/g, '$1')
  // 图片、链接
  text = text.replace(/!\[([^\]]*)\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g, '$1：$2')
  text = text.replace(/\[([^\]]+)\]\(([^)\s]+)(?:\s+"[^"]*")?\)/g, '$1（$2）')
  // 标题
  text = text.replace(/^[ \t]{0,3}#{1,6}[ \t]+/gm, '')
  // 加粗 / 斜体 / 删除线
  text = text.replace(/\*\*([^*\n]+)\*\*/g, '$1')
  text = text.replace(/__([^_\n]+)__/g, '$1')
  text = text.replace(/(?<!\*)\*([^*\n]+)\*(?!\*)/g, '$1')
  text = text.replace(/(?<!_)_([^_\n]+)_(?!_)/g, '$1')
  text = text.replace(/~~([^~\n]+)~~/g, '$1')
  // 引用和列表
  text = text.replace(/^[ \t]*>[ \t]?/gm, '')
  text = text.replace(/^[ \t]*[-*+][ \t]+/gm, '• ')
  // 分隔线
  text = text.replace(/^[ \t]*(?:-{3,}|\*{3,}|_{3,})[ \t]*$/gm, '')
  // 简单 HTML 换行
  text = text.replace(/<br\s*\/?>/gi, '\n')
  return text.replace(/[ \t]+$/gm, '').replace(/\n{3,}/g, '\n\n').trim()
}

/** 兼容旧调用方（QQ 通道沿用原名）。 */
export const formatForQQ = formatForPlainText

function findKoishiBot(ctx: Context, platform: string, selfId: string): any {
  const bots: any = (ctx as any).bots
  if (!bots) {
    return undefined
  }
  const matcher = (bot: any) => bot?.platform === platform && bot?.selfId === selfId
  if (typeof bots.find === 'function') {
    return bots.find(matcher)
  }
  if (typeof bots.values === 'function') {
    return Array.from(bots.values()).find(matcher)
  }
  return Array.isArray(bots) ? bots.find(matcher) : undefined
}

function findKoishiBotByPlatform(ctx: Context, platform: string): any {
  const bots: any = (ctx as any).bots
  if (!bots) {
    return undefined
  }
  const matcher = (bot: any) => bot?.platform === platform
  if (typeof bots.find === 'function') {
    return bots.find(matcher)
  }
  if (typeof bots.values === 'function') {
    return Array.from(bots.values()).find(matcher)
  }
  return Array.isArray(bots) ? bots.find(matcher) : undefined
}

function sqlUtc(ms: number): string {
  return new Date(ms).toISOString().slice(0, 23).replace('T', ' ')
}

function errorCode(error: unknown): string {
  const detail = errorDetail(error)
  return (detail || 'Error').replace(/\s+/g, ' ').slice(0, 64)
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : String(error)
}

/** 提取 QQ 适配器的真实错误：Koishi MessageEncoder 会把 HttpError 包进 AggregateError.errors。 */
function errorDetail(error: unknown): string {
  if (!error || typeof error !== 'object') {
    return String(error ?? '')
  }
  const e = error as any
  const parts: string[] = []
  if (Array.isArray(e.errors) && e.errors.length > 0) {
    for (const inner of e.errors) {
      parts.push(singleErrorDetail(inner))
    }
  } else {
    parts.push(singleErrorDetail(e))
  }
  return parts.filter(Boolean).join(' | ')
}

function singleErrorDetail(error: any): string {
  const data = error?.response?.data
  if (data !== undefined) {
    if (typeof data === 'string') {
      return data
    }
    try {
      return JSON.stringify(data)
    } catch {
      return String(data)
    }
  }
  if (error?.message) {
    return String(error.message)
  }
  if (error?.name) {
    return String(error.name)
  }
  try {
    return JSON.stringify(error)
  } catch {
    return String(error)
  }
}
