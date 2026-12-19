<script setup lang="ts">
/**
 * 阅读页右侧的单篇提问。答案按 Markdown 渲染，引用按钮滚到正文里的标题。
 */
import { askDocs } from '@/shared/api/docs-api'
import { ApiBusinessError } from '@/shared/api/http'
import { hasSession } from '@/shared/auth/session'
import type { DocsCitation } from '@/shared/types/api.types'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { renderDocsMarkdown } from './renderDocsMarkdown'

const props = defineProps<{
  docId: string
}>()

const emit = defineEmits<{
  jump: [anchor: string]
}>()

const route = useRoute()
const open = ref(true)
const question = ref('')
const asking = ref(false)
const answer = ref('')
const citations = ref<DocsCitation[]>([])
const error = ref('')

const suggestions = ['核心观点是什么？', '有哪些关键结论？', '请总结本文要点']
const answerHtml = computed(() => renderDocsMarkdown(answer.value, [], []))

const loginTo = computed(() => ({
  path: '/login',
  query: { redirect: route.fullPath },
}))

/** 换一篇时清掉上一篇的答案，避免串到新文档。 */
watch(
  () => props.docId,
  () => {
    question.value = ''
    answer.value = ''
    citations.value = []
    error.value = ''
  },
)

/** 登录、额度和索引失败都说人话。其它错误保留服务端原文。 */
function readable(cause: unknown): string {
  if (cause instanceof ApiBusinessError && cause.code === 'UNAUTHORIZED') {
    return '请先登录后再提问'
  }
  if (cause instanceof ApiBusinessError && cause.code === 'QUOTA_EXCEEDED') {
    return '今日额度已用完'
  }
  if (cause instanceof ApiBusinessError && cause.code === 'NOT_FOUND') {
    return '这篇文档不存在'
  }
  if (cause instanceof ApiBusinessError && cause.code === 'UNAVAILABLE') {
    return '提问暂不可用'
  }
  return cause instanceof Error ? cause.message : '提问失败'
}

/** 快捷问题只填进输入框，由用户自己决定是否发送。 */
function pickSuggestion(text: string) {
  if (!hasSession() || asking.value) {
    return
  }
  question.value = text
  error.value = ''
}

/** 空白问题不发请求。答案和引用一起换掉，失败时清掉旧答案。 */
async function submit() {
  const q = question.value.trim()
  if (!q || asking.value || !hasSession()) {
    return
  }
  asking.value = true
  error.value = ''
  answer.value = ''
  citations.value = []
  try {
    const result = await askDocs(props.docId, q)
    answer.value = result.answer
    citations.value = result.citations ?? []
  } catch (cause) {
    answer.value = ''
    citations.value = []
    error.value = readable(cause)
  } finally {
    asking.value = false
  }
}

/** 答案里的 [小节名](#anchor) 链接不外跳，统一交给正文滚动定位。 */
function onAnswerClick(event: MouseEvent) {
  const target = event.target as HTMLElement | null
  const link = target?.closest('a')
  if (!link) {
    return
  }
  const href = link.getAttribute('href')
  if (!href || !href.startsWith('#')) {
    return
  }
  event.preventDefault()
  const raw = href.slice(1)
  let anchor = raw
  try {
    anchor = decodeURIComponent(raw)
  } catch {
    // 保留原始锚点，交给正文查找。
  }
  emit('jump', anchor)
}
</script>

<template>
  <section
    class="overflow-hidden rounded-2xl border border-[var(--color-border)] bg-[var(--color-surface-card)] shadow-[0_8px_24px_-18px_rgba(15,23,42,0.35)]"
  >
    <div class="flex items-center justify-between gap-2 border-b border-[var(--color-border)] bg-[color-mix(in_srgb,var(--color-brand-primary)_5%,var(--color-surface-card))] px-4 py-3">
      <div class="flex min-w-0 items-center gap-2.5">
        <span class="flex h-8 w-8 shrink-0 items-center justify-center rounded-xl bg-[var(--color-brand-primary)] text-sm font-semibold text-white shadow-sm">
          问
        </span>
        <div class="min-w-0">
          <h2 class="text-sm font-semibold text-[var(--color-text-main)]">就这篇提问</h2>
          <p class="truncate text-[11px] text-[var(--color-text-muted)]">只基于本文回答，并标注引用小节</p>
        </div>
      </div>
      <button
        type="button"
        class="shrink-0 rounded-lg px-2 py-1 text-xs text-[var(--color-text-muted)] transition-colors hover:bg-[var(--color-surface-muted)] hover:text-[var(--color-text-main)]"
        :aria-expanded="open"
        @click="open = !open"
      >
        {{ open ? '收起' : '展开' }}
      </button>
    </div>

    <div v-if="open" class="flex flex-col gap-3 p-4">
      <div
        v-if="!hasSession()"
        class="rounded-xl border border-dashed border-[var(--color-border)] bg-[var(--color-surface-bg)] px-3 py-2.5 text-xs text-[var(--color-text-muted)]"
      >
        登录后才能就这篇提问。
        <RouterLink :to="loginTo" class="font-medium text-[var(--color-brand-primary)] hover:underline">
          去登录 →
        </RouterLink>
      </div>

      <form class="flex flex-col gap-2.5" @submit.prevent="submit">
        <textarea
          v-model="question"
          rows="3"
          class="w-full resize-none rounded-xl border border-[var(--color-border)] bg-[var(--color-surface-bg)] px-3 py-2.5 text-sm leading-relaxed text-[var(--color-text-main)] placeholder:text-[var(--color-text-muted)] focus:border-[var(--color-brand-primary)] focus:outline-none focus:ring-2 focus:ring-[color-mix(in_srgb,var(--color-brand-primary)_20%,transparent)] disabled:cursor-not-allowed disabled:opacity-60"
          placeholder="问问这篇文档，例如：核心观点是什么？"
          :disabled="!hasSession() || asking"
          @keydown.ctrl.enter.prevent="submit"
          @keydown.meta.enter.prevent="submit"
        />
        <div class="flex items-center justify-between gap-2">
          <span class="text-[11px] text-[var(--color-text-muted)]">Ctrl / ⌘ + Enter 发送</span>
          <button
            type="submit"
            class="inline-flex items-center gap-1.5 rounded-xl bg-[var(--color-brand-primary)] px-4 py-2 text-sm font-medium text-white shadow-sm transition-opacity hover:opacity-90 disabled:cursor-not-allowed disabled:opacity-45"
            :disabled="!hasSession() || asking || !question.trim()"
          >
            <span v-if="asking" class="h-3 w-3 animate-spin rounded-full border-2 border-white/40 border-t-white" aria-hidden="true" />
            {{ asking ? '正在问…' : '提问' }}
          </button>
        </div>
      </form>

      <div
        v-if="!answer && !asking && !error"
        class="flex flex-col gap-2 rounded-xl border border-[var(--color-border)] bg-[var(--color-surface-bg)] p-3"
      >
        <p class="text-[11px] text-[var(--color-text-muted)]">可以这样问</p>
        <div class="flex flex-wrap gap-1.5">
          <button
            v-for="item in suggestions"
            :key="item"
            type="button"
            class="rounded-full border border-[var(--color-border)] bg-[var(--color-surface-card)] px-2.5 py-1 text-xs text-[var(--color-text-main)] transition-colors hover:border-[var(--color-brand-primary)] hover:text-[var(--color-brand-primary)] disabled:cursor-not-allowed disabled:opacity-50"
            :disabled="!hasSession() || asking"
            @click="pickSuggestion(item)"
          >
            {{ item }}
          </button>
        </div>
      </div>

      <p
        v-if="error"
        class="rounded-xl border border-[color-mix(in_srgb,var(--color-danger)_25%,var(--color-border))] bg-[color-mix(in_srgb,var(--color-danger)_7%,var(--color-surface-card))] px-3 py-2 text-xs text-[var(--color-danger)]"
      >
        {{ error }}
      </p>

      <div
        v-if="asking"
        class="flex items-center gap-2 rounded-xl bg-[var(--color-surface-bg)] px-3 py-3 text-xs text-[var(--color-text-muted)]"
      >
        <span class="h-3 w-3 animate-spin rounded-full border-2 border-[var(--color-border-strong)] border-t-[var(--color-brand-primary)]" aria-hidden="true" />
        正在阅读本文并整理回答…
      </div>

      <div
        v-if="answer && !asking"
        class="rounded-xl border border-[var(--color-border)] bg-[var(--color-surface-bg)] px-3.5 py-3"
      >
        <div class="mb-1.5 flex items-center gap-1.5 text-[11px] font-medium text-[var(--color-text-muted)]">
          <span class="h-1.5 w-1.5 rounded-full bg-[var(--color-brand-primary)]" aria-hidden="true" />
          回答
        </div>
        <div class="docs-answer md-content break-words" v-html="answerHtml" @click="onAnswerClick" />

        <div v-if="citations.length" class="mt-3 flex flex-col gap-1.5 border-t border-dashed border-[var(--color-border)] pt-2.5">
          <p class="text-[11px] text-[var(--color-text-muted)]">引用到的小节（点击跳转）</p>
          <div class="flex flex-wrap gap-1.5">
            <button
              v-for="(cite, index) in citations"
              :key="`${cite.anchor}-${index}`"
              type="button"
              class="inline-flex max-w-full items-start gap-1 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface-card)] px-2 py-1 text-left text-xs leading-snug text-[var(--color-text-main)] transition-colors hover:border-[var(--color-brand-primary)] hover:text-[var(--color-brand-primary)]"
              @click="emit('jump', cite.anchor)"
            >
              <span class="font-semibold text-[var(--color-brand-primary)]">#</span>
              <span class="min-w-0 break-words">{{ cite.quote }}</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.docs-answer {
  font-size: 0.875rem;
  line-height: 1.7;
}

.docs-answer :deep(p) {
  margin: 0.45rem 0;
}

.docs-answer :deep(ul),
.docs-answer :deep(ol) {
  margin: 0.45rem 0;
  padding-left: 1.25rem;
}

.docs-answer :deep(li) {
  margin: 0.2rem 0;
}

.docs-answer :deep(strong) {
  font-weight: 650;
}

.docs-answer :deep(a) {
  color: var(--color-brand-primary);
  text-decoration: underline;
  text-underline-offset: 2px;
  cursor: pointer;
}

.docs-answer :deep(pre) {
  margin: 0.6rem 0;
}

.docs-answer :deep(code) {
  font-size: 0.82em;
}
</style>
