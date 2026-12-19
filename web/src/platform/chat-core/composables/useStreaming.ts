import { authHeaders, withRequestId } from '@/shared/api/http'
import { clearSession } from '@/shared/auth/session'
import type { AgentStreamEvent, ChatStreamRequest, KnowledgeRetrievalDetail } from '@/shared/types/api.types'

/**
 * SSE 流式消费。只把 text_block_delta 交给业务追加正文。
 */

/**
 * 服务端事件名。与后端 `AgentStreamEvent` 的常量一一对应，改一边就要改另一边。
 */
export const STREAM_EVENT = {
  /** 追加语义：接在前文后面。 */
  DELTA: 'text_block_delta',
  /** 替换语义：整段覆盖。 */
  RESULT: 'agent_result',
  /** 这一帧没有正文，只是「还在生成」（危机档扣住增量时会连发）。 */
  GENERATING: 'generating',
  /** 这一轮失败，text 是错误码。 */
  ERROR: 'error',
  TOOL_CALL_START: 'tool_call_start',
  REQUIRE_USER_CONFIRM: 'require_user_confirm',
  /** 一次知识检索的详情（text 是 JSON）。只给 /rag 展示与评测采集，不进正文。 */
  RETRIEVAL: 'knowledge_retrieval',
} as const

/** 默认空闲上限：这么久没收到任何字节就判定连接挂死。 */
export const DEFAULT_IDLE_TIMEOUT_MS = 90_000

/** 空闲超时。和网络错误分开，前端才好给出「长时间没有数据」而不是「发送失败」。 */
export class StreamIdleError extends Error {
  constructor(timeoutMs: number) {
    super(`流式响应已 ${Math.round(timeoutMs / 1000)} 秒没有数据`)
    this.name = 'StreamIdleError'
  }
}

export interface StreamHandlers {
  /** 文本增量（text_block_delta） */
  onDelta: (text: string) => void
  /**
   * 结束态全文（agent_result）。人设/危机攒齐后只走这里。
   * 有增量时也会再给一次，应用侧应整段替换而不是追加。
   */
  onFinal?: (text: string) => void
  /** 非正文事件的轻提示，例如等待确认 */
  onStatus?: (message: string) => void
  /** 服务端明确报错。已生成的正文应保留，只把提示显示出来。 */
  onError?: (code: string) => void
  /** 还在生成但暂时没有正文（危机档的空白期），用来顶住「界面像卡住」。 */
  onGenerating?: () => void
  /** 帧序号跳号：中间丢了 missing 帧，正文可能不完整。 */
  onGap?: (missing: number) => void
  /** 流正常或中止结束后回调 */
  onDone?: () => void
  /** 一次 knowledge_search 执行完的检索详情（实时）。 */
  onRetrieval?: (detail: KnowledgeRetrievalDetail) => void
}

/** startStream 的可调项。 */
export interface StreamOptions {
  /** 空闲上限（毫秒）。0 表示不检测；默认 {@link DEFAULT_IDLE_TIMEOUT_MS}。 */
  idleTimeoutMs?: number
}

/** 默认走 WEB ChatUi；API 控制台传 `/api/agent/chat/stream`。 */
export const DEFAULT_CHAT_STREAM_PATH = '/api/chat/stream'

/** 一次流内部的帧状态：只用来判重与发现缺口。 */
interface SeqState {
  lastSeq: number
}

/**
 * 发起流式对话。路径可覆盖，默认 {@link DEFAULT_CHAT_STREAM_PATH}。
 */
export function useStreaming() {
  /**
   * 解析 SSE：按行缓冲，遇到 data: 后尝试 JSON。
   * 流结束以 reader 完成或 abort 为准，不依赖 [DONE]。
   * @param streamPath 相对站点根的 SSE 路径；空则用默认 WEB 路径
   * @param options 空闲超时等可调项
   */
  async function startStream(
    payload: ChatStreamRequest,
    handlers: StreamHandlers,
    signal?: AbortSignal,
    streamPath: string = DEFAULT_CHAT_STREAM_PATH,
    options: StreamOptions = {},
  ): Promise<void> {
    const path = (streamPath || DEFAULT_CHAT_STREAM_PATH).trim() || DEFAULT_CHAT_STREAM_PATH
    const response = await fetch(path, {
      method: 'POST',
      headers: authHeaders(),
      body: JSON.stringify(payload),
      signal,
    })

    if (response.status === 401) {
      clearSession()
      throw new Error('未授权或登录已失效，请重新登录')
    }

    if (response.status === 503) {
      throw new Error(withRequestId('服务暂不可用（503）', response))
    }

    // 额度用尽等业务失败仍是 HTTP 200 加 JSON，不能当成空的事件流。
    if (!response.ok || (response.headers.get('Content-Type') || '').includes('application/json')) {
      const raw = await response.text()
      throw new Error(withRequestId(parseErrorMessage(raw, response.status), response))
    }

    if (!response.body) {
      throw new Error(withRequestId('响应没有可读流', response))
    }

    const idleTimeoutMs = options.idleTimeoutMs ?? DEFAULT_IDLE_TIMEOUT_MS
    const reader = response.body.getReader()
    const decoder = new TextDecoder('utf-8')
    const state: SeqState = { lastSeq: 0 }
    let buffer = ''
    let idleTimer: ReturnType<typeof setTimeout> | undefined
    let idleFired = false

    // 没数据就取消 reader：卡死的连接不该让界面一直显示「生成中」。
    const armIdle = () => {
      if (idleTimeoutMs <= 0) {
        return
      }
      if (idleTimer) {
        clearTimeout(idleTimer)
      }
      idleTimer = setTimeout(() => {
        idleFired = true
        void reader.cancel('idle timeout')
      }, idleTimeoutMs)
    }

    try {
      armIdle()
      while (true) {
        const { done, value } = await reader.read()
        if (done) {
          break
        }
        armIdle()
        buffer += decoder.decode(value, { stream: true })
        buffer = consumeSseBuffer(buffer, handlers, state)
      }
      if (buffer.trim()) {
        consumeSseBuffer(buffer + '\n\n', handlers, state)
      }
      if (idleFired) {
        throw new StreamIdleError(idleTimeoutMs)
      }
    } finally {
      if (idleTimer) {
        clearTimeout(idleTimer)
      }
      handlers.onDone?.()
    }
  }

  return { startStream }
}

/** 从可能的 ApiResult 文本里取出可读错误。 */
function parseErrorMessage(raw: string, status: number): string {
  if (!raw) {
    return `请求失败（HTTP ${status}）`
  }
  try {
    const body = JSON.parse(raw) as { message?: string; code?: string; ok?: boolean }
    if (body.code === 'QUOTA_EXCEEDED') {
      return '今日额度已用完'
    }
    if (body.code === 'CONFLICT') {
      return '这次请求已经提交过'
    }
    if (body.message) {
      return body.message
    }
    if (body.code) {
      return body.code
    }
  } catch {
    // 非 JSON 时退回原文截断
  }
  return raw.length > 200 ? `${raw.slice(0, 200)}…` : raw
}

/**
 * 消费完整 SSE 事件块，返回未拼完的残留。
 */
function consumeSseBuffer(buffer: string, handlers: StreamHandlers, state: SeqState): string {
  const parts = buffer.split(/\r?\n\r?\n/)
  const rest = parts.pop() ?? ''
  for (const block of parts) {
    dispatchSseBlock(block, handlers, state)
  }
  return rest
}

/** 处理单个 SSE 事件块中的 data 行。 */
function dispatchSseBlock(block: string, handlers: StreamHandlers, state: SeqState): void {
  const lines = block.split(/\r?\n/)
  let frameId: number | undefined
  let data: string | undefined
  for (const line of lines) {
    if (line.startsWith('id:')) {
      const parsed = Number.parseInt(line.slice(3).trim(), 10)
      if (Number.isFinite(parsed)) {
        frameId = parsed
      }
      continue
    }
    if (line.startsWith('data:')) {
      data = line.slice(5).trim()
    }
  }

  // 序号只用于判重与发现缺口：重发的帧丢掉，跳号报一次。
  if (frameId !== undefined) {
    if (frameId <= state.lastSeq) {
      return
    }
    if (state.lastSeq > 0 && frameId > state.lastSeq + 1) {
      handlers.onGap?.(frameId - state.lastSeq - 1)
    }
    state.lastSeq = frameId
  }

  if (!data || data === '[DONE]') {
    return
  }
  let event: AgentStreamEvent
  try {
    event = JSON.parse(data) as AgentStreamEvent
  } catch {
    return
  }
  const type = (event.type || '').toLowerCase()
  const text = event.text ?? ''
  if (type === STREAM_EVENT.ERROR) {
    handlers.onError?.(text || 'UNKNOWN')
    return
  }
  if (type === STREAM_EVENT.GENERATING) {
    handlers.onGenerating?.()
    return
  }
  if (type === STREAM_EVENT.RETRIEVAL) {
    try {
      const detail = JSON.parse(text) as KnowledgeRetrievalDetail
      handlers.onRetrieval?.(detail)
    } catch {
      // 详情解析失败只丢这一块展示，不影响正文。
    }
    return
  }
  if (type === STREAM_EVENT.DELTA) {
    if (text) {
      handlers.onDelta(text)
    }
    return
  }
  // endsWith 兼容更早的服务端拼法（事件名前缀可能变），主名以常量比对。
  if (type === STREAM_EVENT.RESULT || type.endsWith(STREAM_EVENT.RESULT)) {
    if (text) {
      handlers.onFinal?.(text)
    }
    return
  }
  if (type.includes(STREAM_EVENT.REQUIRE_USER_CONFIRM) || type === STREAM_EVENT.REQUIRE_USER_CONFIRM) {
    handlers.onStatus?.(text ? `等待确认：${text}` : '等待用户确认')
    return
  }
  if (type.includes('tool_call') && text) {
    handlers.onStatus?.(`工具：${text}`)
  }
}
