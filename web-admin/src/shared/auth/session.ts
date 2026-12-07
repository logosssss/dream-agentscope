/**
 * 管理员会话（登录后拿到的令牌与身份）。
 *
 * 后端令牌是随机不透明串，不是 JWT；前端只负责保存与失效判断。
 * 过期时间按 UTC 解析——后端返回的是不带时区的 LocalDateTime。
 */

const KEY = 'agentscope.admin.session'

export interface AdminSession {
  /** 会话令牌。放 Authorization: Bearer 里。 */
  token: string
  /** 过期时间，UTC ISO 字符串（不带时区）。 */
  expiresAt: string
  /** 登录名。 */
  username: string
  /** 显示名。 */
  displayName: string
  /** SUPER_ADMIN / ADMIN / VIEWER。 */
  role: string
  /** 是否要求改密。 */
  mustChangePassword: boolean
}

/** 把不带时区的时间串按 UTC 解析。解析不了返回 NaN。 */
export function parseUtc(value: string): number {
  const trimmed = value.trim()
  if (!trimmed) {
    return Number.NaN
  }
  return Date.parse(/[zZ]|[+-]\d\d:\d\d$/.test(trimmed) ? trimmed : `${trimmed}Z`)
}

/** 读取会话。没有、结构不对或已过期都返回 null，并顺手清掉坏值。 */
export function loadSession(now: number = Date.now()): AdminSession | null {
  let raw: string | null
  try {
    raw = localStorage.getItem(KEY)
  } catch {
    return null
  }
  if (!raw) {
    return null
  }
  try {
    const parsed = JSON.parse(raw) as Partial<AdminSession>
    if (!parsed || typeof parsed.token !== 'string' || !parsed.token) {
      clearSession()
      return null
    }
    const expiresAt = typeof parsed.expiresAt === 'string' ? parsed.expiresAt : ''
    const expiry = parseUtc(expiresAt)
    if (!Number.isNaN(expiry) && expiry <= now) {
      clearSession()
      return null
    }
    return {
      token: parsed.token,
      expiresAt,
      username: parsed.username ?? '',
      displayName: parsed.displayName || parsed.username || '',
      role: parsed.role ?? '',
      mustChangePassword: parsed.mustChangePassword === true,
    }
  } catch {
    clearSession()
    return null
  }
}

/** 保存会话。写失败（隐私模式）不挡登录，只是刷新后要重登。 */
export function saveSession(session: AdminSession): void {
  try {
    localStorage.setItem(KEY, JSON.stringify(session))
  } catch {
    // 写不进去不影响本次使用
  }
}

/** 清空会话。 */
export function clearSession(): void {
  try {
    localStorage.removeItem(KEY)
  } catch {
    // 忽略
  }
}

/** 是否已登录且未过期。 */
export function hasLiveSession(now: number = Date.now()): boolean {
  return loadSession(now) !== null
}
