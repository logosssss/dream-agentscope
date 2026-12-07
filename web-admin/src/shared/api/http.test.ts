import { beforeEach, describe, expect, it, vi } from 'vitest'
import { adminHeaders } from './http'
import { saveSession } from '@/shared/auth/session'

/**
 * 管理端鉴权头组装。
 * 关键约束：有登录会话就带 Bearer，没有才退化成本地 VITE_ADMIN_TOKEN；
 * 现网不再由 Nginx 代填令牌，所以「没有凭据时不带 X-Caller-Token」必须锁住。
 */
describe('adminHeaders', () => {
  beforeEach(() => {
    vi.unstubAllEnvs()
    localStorage.clear()
  })

  it('有会话时带 Bearer 且不带 X-Caller-Token', () => {
    vi.stubEnv('VITE_ADMIN_TOKEN', 'local-admin-token')
    saveSession({
      token: 'session-token',
      expiresAt: '2099-01-01T00:00:00',
      username: 'admin',
      displayName: '初始管理员',
      role: 'SUPER_ADMIN',
      mustChangePassword: false,
    })

    const headers = adminHeaders()

    expect(headers.get('Authorization')).toBe('Bearer session-token')
    expect(headers.has('X-Caller-Token')).toBe(false)
    expect(headers.get('Content-Type')).toBe('application/json')
  })

  it('没有会话时退回本地令牌', () => {
    vi.stubEnv('VITE_ADMIN_TOKEN', '  local-admin-token  ')

    expect(adminHeaders().get('X-Caller-Token')).toBe('local-admin-token')
  })

  it('都没有时不带任何凭据（交给后端 401 再跳登录）', () => {
    vi.stubEnv('VITE_ADMIN_TOKEN', '')

    const headers = adminHeaders()

    expect(headers.has('X-Caller-Token')).toBe(false)
    expect(headers.has('Authorization')).toBe(false)
  })

  it('带上已记住的操作人', () => {
    vi.stubEnv('VITE_ADMIN_TOKEN', 'local-admin-token')
    localStorage.setItem('agentscope.admin.operatorId', 'ops-7')

    expect(adminHeaders().get('X-Operator-Id')).toBe('ops-7')
  })
})
