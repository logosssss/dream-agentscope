import { apiJson, LOGIN_PATH } from '@/shared/api/http'

/**
 * 管理端登录相关接口。登录失败是 200 + ok=false，错误信息由 apiJson 抛出。
 */

export interface AdminLoginResult {
  token: string
  expiresAt: string
  username: string
  displayName: string
  role: string
  mustChangePassword: boolean
}

export interface AdminProfile {
  username: string
  displayName: string
  role: string
  mustChangePassword: boolean
}

/** 登录。成功返回令牌与身份，失败抛错（文案由后端给）。 */
export function loginAdmin(username: string, password: string): Promise<AdminLoginResult> {
  return apiJson<AdminLoginResult>('/api/admin/auth/login', {
    method: 'POST',
    body: JSON.stringify({ username: username.trim(), password }),
  })
}

/** 登出。过期或网络失败都吞掉，前端直接跳登录页。 */
export async function logoutAdmin(): Promise<void> {
  try {
    await apiJson<void>('/api/admin/auth/logout', { method: 'POST' })
  } catch {
    // 退出失败不该把用户困在页面里
  }
}

/** 当前登录人。用于校验本地会话是否还有效。 */
export function loadAdminProfile(): Promise<AdminProfile> {
  return apiJson<AdminProfile>('/api/admin/auth/me')
}

/** 登录页路径。 */
export { LOGIN_PATH }
