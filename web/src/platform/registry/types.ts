import type { Component } from 'vue'

/**
 * Agent 插件注册契约。新增 Agent 时实现一份并加入 registry 列表即可。
 */
export interface AgentRegistration {
  /** 与后端 agentId 对齐，例如 companion-v1 */
  id: string
  /** 前端路由段，例如 companion → /companion */
  slug: string
  /** 导航显示名 */
  name: string
  /** 导航里的一句话要点（说明这个入口是干什么的，避免只靠名字猜） */
  description?: string
  /** 是否为测试/演示入口；为 true 时导航归到「测试入口」分组，不混在正式对话助手里 */
  lab?: boolean
  /** 侧栏图标标识，由 AgentSwitcher 解释 */
  icon: string
  /** 进入该 Agent 时写入 --color-brand-primary */
  themeColor: string
  /** 是否支持知识库归属：知识库建库时的「归属 Agent」只列打了这个标的 Agent */
  knowledgeBase?: boolean
  /** 异步加载主视图 */
  component: () => Promise<Component>
}
