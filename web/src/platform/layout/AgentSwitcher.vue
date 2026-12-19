<script setup lang="ts">
/**
 * 平台主导航（左侧）。把原先一列单字图标（两个「知」、两个「评」）改为分组 + 全名 + 一句话要点：
 * - 对话助手：智能搭子、知识库问答；
 * - 内容管理：知识库管理（文档/索引）、使用文档（公开只读站）；
 * - 质量与运营：RAG 评测、用量、反馈；
 * - 效率与账号：待办、附件、API 控制台、账号与数据；
 * 可折叠成原来的窄轨（折叠状态记在本机 localStorage）；折叠时悬停仍可看「名称：要点」提示。
 */
import { agentList } from '@/platform/registry'
import type { AgentRegistration } from '@/platform/registry/types'
import { useThemeStore } from '@/platform/theme/useThemeStore'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'

interface NavItem {
  to: string
  label: string
  hint: string
  glyph: string
}

interface NavSection {
  title: string
  items: NavItem[]
}

const NAV_COLLAPSED_KEY = 'dsh:nav-collapsed'

const route = useRoute()
const theme = useThemeStore()
const currentSlug = computed(() => {
  const seg = route.path.split('/').filter(Boolean)[0]
  return seg || ''
})

/** 每个 Agent 的主导航字形：问答用「问」、速记用「记」，避免和知识库管理、评测重字。 */
const AGENT_GLYPHS: Record<string, string> = {
  'companion-v1': '搭',
  'rag-v1': '问',
}

function agentGlyph(agent: AgentRegistration): string {
  return AGENT_GLYPHS[agent.id] || agent.name.slice(0, 1)
}

/** 正式对话助手与测试入口分开列，减少正式导航里的干扰。 */
const agentSections = computed(() => {
  const assistant = agentList.filter((agent) => !agent.lab)
  const lab = agentList.filter((agent) => agent.lab)
  const out: { title: string; agents: AgentRegistration[] }[] = []
  if (assistant.length) {
    out.push({ title: '对话助手', agents: assistant })
  }
  if (lab.length) {
    out.push({ title: '测试入口', agents: lab })
  }
  return out
})

/** 平台功能入口：名称 + 一句话要点，用户不用猜「这是管理还是对话」。 */
const sections: NavSection[] = [
  {
    title: '内容管理',
    items: [
      { to: '/kb', label: '知识库管理', hint: '文档上传 · 编辑 · 索引', glyph: '知' },
      { to: '/docs', label: '使用文档', hint: '公开只读文档站', glyph: '文' },
    ],
  },
  {
    title: '质量与运营',
    items: [
      { to: '/eval', label: 'RAG 评测', hint: '数据集 · 打分 · 改判', glyph: '评' },
      { to: '/usage', label: '用量', hint: '请求 · Token · 费用', glyph: '量' },
      { to: '/feedback', label: '反馈', hint: '问题与建议', glyph: '馈' },
    ],
  },
  {
    title: '效率与账号',
    items: [
      { to: '/todos', label: '待办', hint: '任务与提醒', glyph: '办' },
      { to: '/attachments', label: '附件', hint: '上传与下载文件', glyph: '附' },
      { to: '/api-console', label: 'API 控制台', hint: '程序调用与调试', glyph: 'API' },
      { to: '/privacy', label: '账号与数据', hint: '账号信息 · 数据删除', glyph: '数' },
    ],
  },
]

function readInitialCollapsed(): boolean {
  try {
    const stored = window.localStorage.getItem(NAV_COLLAPSED_KEY)
    if (stored != null) {
      return stored === '1'
    }
    return window.innerWidth < 1180
  } catch {
    return false
  }
}

const collapsed = ref(readInitialCollapsed())

function toggleCollapsed() {
  collapsed.value = !collapsed.value
  try {
    window.localStorage.setItem(NAV_COLLAPSED_KEY, collapsed.value ? '1' : '0')
  } catch {
    // 存不了就只在本次会话生效。
  }
}

function agentTitle(agent: AgentRegistration): string {
  return agent.description ? `${agent.name}：${agent.description}` : agent.name
}
</script>

<template>
  <nav
    class="shrink-0 border-r border-[var(--color-border)] bg-[var(--color-surface-card)] flex flex-col py-3 overflow-y-auto overflow-x-hidden transition-[width] duration-150"
    :class="collapsed ? 'w-14 items-center' : 'w-52'"
    aria-label="主导航"
  >
    <!-- 对话助手（正式 Agent） + 测试入口（lab Agent） -->
    <div v-for="(section, sectionIndex) in agentSections" :key="section.title" class="w-full">
      <template v-if="!collapsed">
        <p
          class="px-3 pb-1.5 text-[10px] font-semibold uppercase tracking-wider text-[var(--color-text-muted)]"
          :class="sectionIndex > 0 ? 'pt-4' : 'pt-0.5'"
        >
          {{ section.title }}
        </p>
      </template>
      <div v-else-if="sectionIndex > 0" class="mx-auto my-2 h-px w-6 bg-[var(--color-border)]" aria-hidden="true" />

      <div class="w-full space-y-0.5">
        <RouterLink
          v-for="agent in section.agents"
          :key="agent.id"
          :to="`/${agent.slug}`"
          class="block w-full"
          :title="collapsed ? agentTitle(agent) : undefined"
          :aria-label="agentTitle(agent)"
        >
          <!-- 视觉样式放在内层 span：浏览器扩展会注入全局 a { color; background-color } 覆盖链接本身的类。 -->
          <span
            class="group flex items-center rounded-lg transition-colors"
            :class="[
              collapsed ? 'mx-auto w-10 justify-center py-1.5' : 'mx-2 gap-2.5 px-2 py-1.5',
              currentSlug === agent.slug
                ? 'text-white shadow-sm'
                : 'text-[var(--color-text-muted)] hover:bg-[var(--color-surface-muted)] hover:text-[var(--color-text-main)]',
            ]"
            :style="currentSlug === agent.slug ? { backgroundColor: agent.themeColor, color: '#fff' } : undefined"
          >
            <span
              class="flex shrink-0 items-center justify-center rounded-lg font-bold leading-none"
              :class="collapsed ? 'h-9 w-9 text-[13px]' : 'h-8 w-8 text-[13px]'"
              :style="currentSlug === agent.slug
                ? { backgroundColor: 'rgba(255,255,255,0.22)', color: '#fff' }
                : { backgroundColor: agent.themeColor, color: '#fff' }"
              aria-hidden="true"
            >
              {{ agentGlyph(agent) }}
            </span>
            <span v-if="!collapsed" class="min-w-0">
              <span class="block truncate text-[13px] font-medium leading-tight">{{ agent.name }}</span>
              <span class="mt-0.5 block truncate text-[10.5px] leading-tight opacity-70">
                {{ agent.description || '' }}
              </span>
            </span>
          </span>
        </RouterLink>
      </div>
    </div>

    <!-- 平台功能分组 -->
    <template v-for="section in sections" :key="section.title">
      <template v-if="!collapsed">
        <p class="px-3 pb-1.5 pt-4 text-[10px] font-semibold uppercase tracking-wider text-[var(--color-text-muted)]">
          {{ section.title }}
        </p>
      </template>
      <div v-else class="mx-auto my-2 h-px w-6 bg-[var(--color-border)]" aria-hidden="true" />

      <div class="w-full space-y-0.5">
        <RouterLink
          v-for="item in section.items"
          :key="item.to"
          :to="item.to"
          class="block w-full"
          :title="collapsed ? `${item.label}：${item.hint}` : undefined"
          :aria-label="`${item.label}：${item.hint}`"
        >
          <!-- 同上：背景/文字颜色放在内层，避免被扩展的全局 a 规则覆盖。 -->
          <span
            class="group flex items-center rounded-lg transition-colors"
            :class="[
              collapsed ? 'mx-auto w-10 justify-center py-1.5' : 'mx-2 gap-2.5 px-2 py-1.5',
              currentSlug === item.to.slice(1)
                ? 'bg-[var(--color-brand-primary)] text-white shadow-sm'
                : 'text-[var(--color-text-muted)] hover:bg-[var(--color-surface-muted)] hover:text-[var(--color-text-main)]',
            ]"
            :style="currentSlug === item.to.slice(1)
              ? { backgroundColor: 'var(--color-brand-primary)', color: '#fff' }
              : undefined"
          >
            <span
              class="flex shrink-0 items-center justify-center rounded-lg font-bold leading-none"
              :class="[
                collapsed ? 'h-9 w-9' : 'h-8 w-8',
                item.glyph.length > 1 ? 'text-[10px]' : 'text-[12px]',
                currentSlug === item.to.slice(1)
                  ? 'bg-white/20 text-white'
                  : 'bg-[var(--color-surface-muted)] text-[var(--color-text-muted)] group-hover:bg-[var(--color-surface-card)]',
              ]"
              aria-hidden="true"
            >
              {{ item.glyph }}
            </span>
            <span v-if="!collapsed" class="min-w-0">
              <span class="block truncate text-[13px] font-medium leading-tight">{{ item.label }}</span>
              <span class="mt-0.5 block truncate text-[10.5px] leading-tight opacity-70">{{ item.hint }}</span>
            </span>
          </span>
        </RouterLink>
      </div>
    </template>

    <!-- 底部：明暗主题 + 折叠/展开导航 -->
    <div
      class="mt-auto w-full border-t border-[var(--color-border)] px-2 pt-2.5 flex"
      :class="collapsed ? 'flex-col items-center gap-1' : 'items-center gap-1'"
    >
      <button
        type="button"
        class="rounded-lg text-xs font-medium text-[var(--color-text-muted)] hover:bg-[var(--color-surface-muted)] hover:text-[var(--color-text-main)] transition-colors"
        :class="collapsed ? 'h-9 w-9' : 'h-8 flex-1'"
        :title="theme.mode === 'dark' ? '切换为浅色' : '切换为深色'"
        :aria-label="theme.mode === 'dark' ? '切换为浅色' : '切换为深色'"
        @click="theme.toggle()"
      >
        {{ theme.mode === 'dark' ? (collapsed ? '浅' : '浅色') : (collapsed ? '深' : '深色') }}
      </button>
      <button
        type="button"
        class="rounded-lg text-xs font-medium text-[var(--color-text-muted)] hover:bg-[var(--color-surface-muted)] hover:text-[var(--color-text-main)] transition-colors"
        :class="collapsed ? 'h-9 w-9' : 'h-8 flex-1'"
        :title="collapsed ? '展开导航（显示名称与说明）' : '收起导航（只留图标）'"
        :aria-label="collapsed ? '展开导航' : '收起导航'"
        :aria-expanded="!collapsed"
        @click="toggleCollapsed"
      >
        <span aria-hidden="true">{{ collapsed ? '»' : '«' }}</span>
        <span v-if="!collapsed" class="ml-1">收起</span>
      </button>
    </div>
  </nav>
</template>
