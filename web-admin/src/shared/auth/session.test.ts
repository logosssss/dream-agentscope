import { beforeEach, describe, expect, it } from 'vitest'
import { clearSession, hasLiveSession, loadSession, parseUtc, saveSession } from './session'

/**
 * 会话保存与过期判断。过期时间按 UTC 解析，这是最容易错的一处。
 */
describe('admin session', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('保存后能读回身份', () => {
    saveSession({
      token: 'tok-1',
      expiresAt: '2099-01-01T00:00:00',
      username: 'admin',
      displayName: '初始管理员',
      role: 'SUPER_ADMIN',
      mustChangePassword: true,
    })

    const session = loadSession()

    expect(session?.token).toBe('tok-1')
    expect(session?.displayName).toBe('初始管理员')
    expect(session?.mustChangePassword).toBe(true)
  })

  it('过期会话读出为 null 并清掉', () => {
    saveSession({
      token: 'tok-1',
      expiresAt: '2020-01-01T00:00:00',
      username: 'admin',
      displayName: '',
      role: 'ADMIN',
      mustChangePassword: false,
    })

    expect(loadSession()).toBeNull()
    expect(localStorage.getItem('agentscope.admin.session')).toBeNull()
    expect(hasLiveSession()).toBe(false)
  })

  it('没有时区的时间串按 UTC 解析', () => {
    expect(parseUtc('2026-12-02T10:00:00')).toBe(Date.parse('2026-12-02T10:00:00Z'))
    expect(parseUtc('2026-12-02T10:00:00Z')).toBe(Date.parse('2026-12-02T10:00:00Z'))
  })

  it('坏数据不抛错', () => {
    localStorage.setItem('agentscope.admin.session', '{not json')
    expect(loadSession()).toBeNull()

    localStorage.setItem('agentscope.admin.session', JSON.stringify({ username: 'admin' }))
    expect(loadSession()).toBeNull()
  })

  it('清理后读不到', () => {
    saveSession({
      token: 'tok-1',
      expiresAt: '2099-01-01T00:00:00',
      username: 'admin',
      displayName: 'admin',
      role: 'ADMIN',
      mustChangePassword: false,
    })
    clearSession()

    expect(loadSession()).toBeNull()
  })
})
