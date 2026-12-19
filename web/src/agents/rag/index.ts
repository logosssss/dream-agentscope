import type { AgentRegistration } from '@/platform/registry/types'

/**
 * 知识库问答 Agent 插件入口。agentId 与后端 rag-v1 对齐；
 * 只挂 knowledge_search，会话列表按 agentId 隔离。
 */
export const ragAgent: AgentRegistration = {
  id: 'rag-v1',
  slug: 'rag',
  name: '知识库问答',
  description: '只答知识库 · 带检索详情',
  icon: 'Book',
  themeColor: '#0ea5e9',
  knowledgeBase: true,
  component: () => import('./views/RagView.vue'),
}
