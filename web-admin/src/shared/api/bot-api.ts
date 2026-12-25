import { apiJson } from '@/shared/api/http'

/** 管理端 Bot 配置、外部用户绑定与群白名单接口。 */

export interface BotConfig {
  id: number
  botId: string
  tenantId: string
  channel: string
  name: string
  enabled: boolean
  secretRef: string
  bindings: number
  createdAt: string
}

export interface BotConfigRequest {
  botId: string
  tenantId: string
  channel: string
  name: string
  secretRef: string
  enabled: boolean
}

export interface BotBinding {
  id: number
  tenantId: string
  channel: string
  botId: string
  botName: string
  externalUserId: string
  userId: string
  createdAt: string
}

export interface BotGroup {
  id: number
  tenantId: string
  channel: string
  botId: string
  externalGroupId: string
  name: string
  defaultActorExternalUserId: string | null
  enabled: boolean
  createdAt: string
}

export interface BotGroupRequest {
  botId: string
  externalGroupId: string
  name: string
  defaultActorExternalUserId?: string
  enabled: boolean
}

export interface BotPushRequest {
  botId: string
  targetType: 'single' | 'group'
  targetId: string
  text: string
}

export interface BotPushResult {
  accepted: boolean
  pushKey: string
}

export interface BotPushSchedule {
  scheduleId: string
  botId: string
  tenantId: string
  targetType: 'single' | 'group'
  targetId: string
  text: string
  mode: 'FIXED' | 'AGENT'
  prompt: string | null
  actorExternalUserId: string | null
  cronExpr: string
  timezone: string
  enabled: boolean
  nextFireAt: string
  lastFireAt: string
  lastStatus: string
  lastError: string
}

export interface BotPushScheduleRequest {
  scheduleId?: string
  botId: string
  targetType: 'single' | 'group'
  targetId: string
  text: string
  mode?: 'FIXED' | 'AGENT'
  prompt?: string
  actorExternalUserId?: string
  cronExpr: string
  timezone?: string
  enabled?: boolean
}

export interface BotPushLog {
  id: number
  pushKey: string | null
  botId: string
  tenantId: string | null
  targetType: 'single' | 'group'
  targetId: string
  content: string
  source: 'MANUAL' | 'SCHEDULE' | 'RETRY'
  scheduleId: string | null
  accepted: boolean
  status: 'ACCEPTED' | 'FAILED'
  errorMessage: string | null
  createdAt: string
}

export interface BotPushPartStatus {
  partNo: number
  status: string
  attempts: number
  errorCode: string | null
  sentAt: string | null
}

export function listBots(): Promise<BotConfig[]> {
  return apiJson<BotConfig[]>('/api/admin/bots')
}

export function saveBot(request: BotConfigRequest): Promise<BotConfig> {
  return apiJson<BotConfig>('/api/admin/bots', { method: 'POST', body: JSON.stringify(request) })
}

export function setBotEnabled(botId: string, enabled: boolean): Promise<boolean> {
  return apiJson<boolean>(
    `/api/admin/bots/${encodeURIComponent(botId)}/${enabled ? 'enable' : 'disable'}`,
    { method: 'POST' },
  )
}

export function listBotBindings(tenantId = '', botId = ''): Promise<BotBinding[]> {
  const q = new URLSearchParams()
  if (tenantId.trim()) q.set('tenantId', tenantId.trim())
  if (botId.trim()) q.set('botId', botId.trim())
  const suffix = q.toString() ? `?${q}` : ''
  return apiJson<BotBinding[]>(`/api/admin/bot-bindings${suffix}`)
}

export function deleteBotBinding(id: number): Promise<boolean> {
  return apiJson<boolean>(`/api/admin/bot-bindings/${id}`, { method: 'DELETE' })
}

export function listBotGroups(botId = ''): Promise<BotGroup[]> {
  const q = new URLSearchParams()
  if (botId.trim()) q.set('botId', botId.trim())
  const suffix = q.toString() ? `?${q}` : ''
  return apiJson<BotGroup[]>(`/api/admin/bot-groups${suffix}`)
}

export function saveBotGroup(request: BotGroupRequest): Promise<BotGroup> {
  return apiJson<BotGroup>('/api/admin/bot-groups', { method: 'POST', body: JSON.stringify(request) })
}

export function setBotGroupEnabled(id: number, enabled: boolean): Promise<boolean> {
  return apiJson<boolean>(`/api/admin/bot-groups/${id}/${enabled ? 'enable' : 'disable'}`, {
    method: 'POST',
  })
}

export function pushBotMessage(request: BotPushRequest): Promise<BotPushResult> {
  return apiJson<BotPushResult>('/api/admin/bot-push', {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export function listBotPushSchedules(): Promise<BotPushSchedule[]> {
  return apiJson<BotPushSchedule[]>('/api/admin/bot-push-schedules')
}

export function saveBotPushSchedule(request: BotPushScheduleRequest): Promise<BotPushSchedule> {
  return apiJson<BotPushSchedule>('/api/admin/bot-push-schedules', {
    method: 'POST',
    body: JSON.stringify(request),
  })
}

export function setBotPushScheduleEnabled(
  scheduleId: string,
  enabled: boolean,
): Promise<BotPushSchedule> {
  return apiJson<BotPushSchedule>(
    `/api/admin/bot-push-schedules/${encodeURIComponent(scheduleId)}/${enabled ? 'enable' : 'disable'}`,
    { method: 'POST' },
  )
}

export function listBotPushLogs(): Promise<BotPushLog[]> {
  return apiJson<BotPushLog[]>('/api/admin/bot-push-logs')
}

export function retryBotPushLog(id: number): Promise<BotPushResult> {
  return apiJson<BotPushResult>(`/api/admin/bot-push-logs/${id}/retry`, { method: 'POST' })
}

export function getBotPushDelivery(pushKey: string): Promise<BotPushPartStatus[]> {
  return apiJson<BotPushPartStatus[]>(
    `/api/admin/bot-push-logs/${encodeURIComponent(pushKey)}/delivery`,
  )
}
