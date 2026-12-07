import { beforeEach, describe, expect, it, vi } from 'vitest'

const apiJson = vi.fn()

vi.mock('@/shared/api/http', () => ({
  apiJson: (...args: unknown[]) => apiJson(...args),
  LOGIN_PATH: 'login',
}))

import { loadAdminProfile, loginAdmin, logoutAdmin } from './auth-api'

/**
 * 登录接口的请求形状：登录不带旧令牌，登出失败也不抛。
 */
describe('auth api', () => {
  beforeEach(() => {
    apiJson.mockReset()
  })

  it('登录提交去空白后的用户名与原始口令', async () => {
    apiJson.mockResolvedValue({ token: 't', expiresAt: '2099-01-01T00:00:00' })

    await loginAdmin('  admin  ', 'Admin#2026-pass')

    expect(apiJson).toHaveBeenCalledWith('/api/admin/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username: 'admin', password: 'Admin#2026-pass' }),
    })
  })

  it('当前登录人走 /me', async () => {
    apiJson.mockResolvedValue({ username: 'admin' })

    await loadAdminProfile()

    expect(apiJson).toHaveBeenCalledWith('/api/admin/auth/me')
  })

  it('登出失败不抛给调用方', async () => {
    apiJson.mockRejectedValue(new Error('boom'))

    await expect(logoutAdmin()).resolves.toBeUndefined()
  })
})
