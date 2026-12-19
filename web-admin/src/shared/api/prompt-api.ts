import { apiJson } from '@/shared/api/http'
import type { PromptStatusView } from '@/shared/types/api.types'

/**
 * 管理端只读 Prompt 状态：管理进程直接读 Nacos 当前 latest 并校验静态模板。
 * 唯一编辑源是 Nacos 控制台 Prompt 管理，这里没有写接口。
 */
export function getPromptStatus(): Promise<PromptStatusView> {
  return apiJson<PromptStatusView>('/api/admin/prompts/status')
}
