<script setup lang="ts">
/**
 * Prompt 状态（只读）：管理进程直接读取 Nacos 当前 latest 版本并校验静态模板。
 * 不提供编辑/发布入口（唯一编辑源是 Nacos 控制台 Prompt 管理），也不展示模板正文。
 */
import { getPromptStatus } from '@/shared/api/prompt-api'
import type { PromptStatusItem, PromptStatusView } from '@/shared/types/api.types'
import { onMounted, ref } from 'vue'

const view = ref<PromptStatusView | null>(null)
const loading = ref(false)
const error = ref('')

async function refresh() {
  loading.value = true
  error.value = ''
  try {
    view.value = await getPromptStatus()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载 Prompt 状态失败'
  } finally {
    loading.value = false
  }
}

function sourceLabel(source: string): string {
  if (source === 'NACOS') return 'Nacos 最新版'
  if (source === 'NACOS_ERROR') return '拉取失败（用兜底）'
  return '代码兜底'
}

function sourceClass(source: string): string {
  if (source === 'NACOS') return 'bg-emerald-100 text-emerald-700'
  if (source === 'NACOS_ERROR') return 'bg-red-100 text-red-700'
  return 'bg-amber-100 text-amber-800'
}

function validityLabel(item: PromptStatusItem): string {
  switch (item.validity) {
    case 'OK':
      return '合法'
    case 'NOT_CONFIGURED':
      return '未配置 Nacos'
    case 'NOT_FOUND':
      return 'Nacos 无此 Prompt'
    case 'BLANK':
      return '模板为空'
    case 'PLACEHOLDER':
      return '存在未提供默认值的变量'
    case 'FETCH_FAILED':
      return '拉取失败'
    default:
      return item.validity
  }
}

onMounted(() => {
  void refresh()
})
</script>

<template>
  <div class="space-y-4 max-w-5xl">
    <div class="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h2 class="text-lg font-semibold">Prompt 状态</h2>
        <p class="text-xs text-[var(--color-text-muted)]">
          只读。Nacos 控制台 Prompt 管理是唯一编辑源；本页由管理进程直接读取 Nacos 当前 latest 版本并校验，
          展示的是「Nacos 当前版本（管理端直接读取）」，不是用户进程内存状态。
        </p>
      </div>
      <button
        type="button"
        class="rounded-md border border-slate-300 px-3 py-1.5 text-sm hover:bg-slate-50 disabled:opacity-50"
        :disabled="loading"
        @click="refresh"
      >
        {{ loading ? '查询中…' : '刷新' }}
      </button>
    </div>

    <div class="rounded-lg border border-slate-200 bg-slate-50 p-3 text-xs leading-relaxed text-[var(--color-text-muted)]">
      <p>
        纳管的 4 条提示词支持双花括号变量（写法同 Nacos 变量，如 query）：模板里的变量会先用 Nacos
        变量列表中配置的「默认值」替换，调用方传入的变量优先覆盖；模板为空，或渲染后仍有未提供默认值的变量，
        会判定为不合法并自动回退到代码兜底。控制台提交并发布新版本后，用户进程通过订阅 latest 热更新、无需重启；
        在本页点「刷新」可确认 Nacos 当前版本与校验结果。本页不展示模板正文。
      </p>
    </div>

    <p v-if="error" class="text-sm text-[var(--color-danger)]">{{ error }}</p>

    <div v-if="view" class="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-[var(--color-text-muted)]">
      <span>
        Nacos 配置：
        <b :class="view.nacosConfigured ? 'text-emerald-700' : 'text-amber-700'">
          {{ view.nacosConfigured ? '已配置' : '未配置（全部使用代码兜底）' }}
        </b>
      </span>
      <span>查询时间（UTC）：{{ view.checkedAt }}</span>
    </div>

    <p v-if="loading && !view" class="text-sm text-[var(--color-text-muted)]">正在读取 Nacos Prompt 状态…</p>

    <div class="overflow-x-auto rounded-lg border border-slate-200 bg-white">
      <table class="w-full text-left text-sm">
        <thead class="bg-slate-50 text-xs text-[var(--color-text-muted)]">
          <tr>
            <th class="px-3 py-2 font-medium">Prompt Key / 用途</th>
            <th class="px-3 py-2 font-medium">当前来源</th>
            <th class="px-3 py-2 font-medium">Nacos 版本</th>
            <th class="px-3 py-2 font-medium">模板校验</th>
            <th class="px-3 py-2 font-medium">错误类别</th>
            <th class="px-3 py-2 font-medium">代码兜底</th>
          </tr>
        </thead>
        <tbody>
          <tr v-if="view && view.items.length === 0">
            <td colspan="6" class="px-3 py-6 text-center text-xs text-[var(--color-text-muted)]">
              没有纳管的 Prompt
            </td>
          </tr>
          <tr
            v-for="item in view?.items || []"
            :key="item.key"
            class="border-t border-slate-200 align-top"
          >
            <td class="px-3 py-2">
              <span class="block font-mono text-xs text-[var(--color-text-main)]">{{ item.key }}</span>
              <span class="block text-xs text-[var(--color-text-muted)]">{{ item.name }} · {{ item.usage }}</span>
            </td>
            <td class="px-3 py-2">
              <span class="inline-block whitespace-nowrap rounded px-1.5 py-0.5 text-xs" :class="sourceClass(item.source)">
                {{ sourceLabel(item.source) }}
              </span>
            </td>
            <td class="px-3 py-2 font-mono text-xs">{{ item.nacosVersion || '—' }}</td>
            <td class="px-3 py-2 text-xs">{{ validityLabel(item) }}</td>
            <td class="px-3 py-2 text-xs text-[var(--color-text-muted)]">{{ item.error || '—' }}</td>
            <td class="px-3 py-2 text-xs">
              <span :class="item.fallbackAvailable ? 'text-emerald-700' : 'text-red-700'">
                {{ item.fallbackAvailable ? '可用' : '不可用' }}
              </span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <p class="text-xs text-[var(--color-text-muted)]">
      提示：在 Nacos 控制台（命名空间 dream-agentScope）的「AI 注册中心 → Prompt 管理」中创建/发布这 4 条 Prompt；
      发布即更新 latest。管理进程与用户进程需配置同一组 NACOS_ADDR / NACOS_NAMESPACE / NACOS_USERNAME / NACOS_PASSWORD。
    </p>
  </div>
</template>
