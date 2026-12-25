import { apiJson } from '@/shared/api/http'

/** 用户端 Bot 绑定管理接口：身份来自登录会话，不传 tenant/user。 */

export interface BotBindCode {
  code: string
  expiresAt: string
}

export interface BotBinding {
  id: number
  channel: string
  botId: string
  botName: string
  externalUserId: string
  createdAt: string
}

export function generateBindCode(): Promise<BotBindCode> {
  return apiJson<BotBindCode>('/api/bot/bind-codes', { method: 'POST' })
}

export function listBotBindings(): Promise<BotBinding[]> {
  return apiJson<BotBinding[]>('/api/bot/bindings')
}

export function unbindBot(bindingId: number): Promise<boolean> {
  return apiJson<boolean>(`/api/bot/bindings/${bindingId}`, { method: 'DELETE' })
}
