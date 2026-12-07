import { clearSession, loadSession } from '@/shared/auth/session'
import { loadOperatorId } from '@/shared/auth/operator'
import type { ApiResult } from '@/shared/types/api.types'

/**
 * 管理端 JSON 调用。身份优先用登录会话令牌，其次本地 VITE_ADMIN_TOKEN。
 *
 * 现网不再由 Nginx 代填 X-Caller-Token：浏览器必须带着会话令牌请求，
 * 否则 401 一律回登录页。
 */

/** 登录页相对 BASE_URL 的路径。 */
export const LOGIN_PATH = 'login'

/** 组装鉴权头。有会话带 Bearer；否则本地联调可带 VITE_ADMIN_TOKEN。 */
export function adminHeaders(extra?: HeadersInit): Headers {
  const headers = new Headers(extra)
  const session = loadSession()
  if (session) {
    headers.set('Authorization', `Bearer ${session.token}`)
  } else {
    const token = import.meta.env.VITE_ADMIN_TOKEN
    if (token && token.trim() !== '') {
      headers.set('X-Caller-Token', token.trim())
    }
  }
  const operator = loadOperatorId()
  if (operator) {
    headers.set('X-Operator-Id', operator)
  }
  if (!headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }
  return headers
}

/** 跳登录页。已经在登录页就不再跳，避免循环刷新。 */
function toLogin(): void {
  clearSession()
  const base = (import.meta.env.BASE_URL || '/').replace(/\/+$/, '')
  const target = `${base}/${LOGIN_PATH}`
  if (typeof window !== 'undefined' && !window.location.pathname.endsWith(`/${LOGIN_PATH}`)) {
    window.location.assign(target)
  }
}

/**
 * JSON API。401 清会话并跳登录页；503/ok=false 都转成 Error。
 */
export async function apiJson<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(path, {
    ...init,
    headers: adminHeaders(init?.headers),
  })

  let body: ApiResult<T> | null = null
  const raw = await response.text()
  if (raw) {
    try {
      body = JSON.parse(raw) as ApiResult<T>
    } catch {
      throw new Error(`响应不是 JSON（HTTP ${response.status}）`)
    }
  }

  if (response.status === 401) {
    toLogin()
    throw new Error(body?.message || '未登录或会话已过期，请重新登录')
  }

  if (response.status === 503) {
    throw new Error(body?.message || '服务暂不可用（503）')
  }

  if (!response.ok) {
    throw new Error(body?.message || `请求失败（HTTP ${response.status}）`)
  }

  if (!body) {
    throw new Error('响应体为空')
  }

  if (!body.ok) {
    throw new Error(body.message || body.code || '业务失败')
  }

  return body.data
}
