import { hasLiveSession } from '@/shared/auth/session'
import { createRouter, createWebHistory } from 'vue-router'

/**
 * 管理端路由。登录页在壳层之外，其余页面要求已登录。
 */
const router = createRouter({
  // BASE_URL 跟 Vite base 走；现网 /ops/ 时路由也要挂在子路径下。
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
    },
    {
      path: '/',
      component: () => import('@/layout/AdminShell.vue'),
      children: [
        { path: '', redirect: '/tenants' },
        {
          path: 'tenants',
          name: 'tenants',
          component: () => import('@/views/TenantsView.vue'),
        },
        {
          path: 'users',
          name: 'users',
          component: () => import('@/views/UsersView.vue'),
        },
        {
          path: 'quotas',
          name: 'quotas',
          component: () => import('@/views/QuotasView.vue'),
        },
        {
          path: 'models',
          name: 'models',
          component: () => import('@/views/ModelsView.vue'),
        },
        {
          path: 'audits',
          name: 'audits',
          component: () => import('@/views/AuditsView.vue'),
        },
        {
          path: 'runs',
          name: 'runs',
          component: () => import('@/views/RunsView.vue'),
        },
        {
          path: 'retention',
          name: 'retention',
          component: () => import('@/views/RetentionView.vue'),
        },
        {
          path: 'schedules',
          name: 'schedules',
          component: () => import('@/views/SchedulesView.vue'),
        },
        {
          path: 'evals',
          name: 'evals',
          component: () => import('@/views/EvalsView.vue'),
        },
        {
          path: 'billing',
          name: 'billing',
          component: () => import('@/views/BillingView.vue'),
        },
        {
          path: 'deletions',
          name: 'deletions',
          component: () => import('@/views/DeletionsView.vue'),
        },
        {
          path: 'tools',
          name: 'tools',
          component: () => import('@/views/ToolsView.vue'),
        },
        {
          path: 'prompts',
          name: 'prompts',
          component: () => import('@/views/PromptsView.vue'),
        },
        {
          path: 'bots',
          name: 'bots',
          component: () => import('@/views/BotsView.vue'),
        },
      ],
    },
    // 本地开发从旧地址（如现网前缀 /ops）进入或路径不存在时，统一回到默认页，
    // 避免登录后 router.replace 命中不了任何路由而白屏。
    { path: '/:pathMatch(.*)*', redirect: '/tenants' },
  ],
})

/**
 * 未登录一律回登录页，并把原地址带上，登录后回跳。
 * 已登录再访问登录页则回首页，避免重复登录。
 */
router.beforeEach((to) => {
  const authed = hasLiveSession()
  if (!authed && to.name !== 'login') {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  if (authed && to.name === 'login') {
    return { path: '/' }
  }
  return true
})

export default router
