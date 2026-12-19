<script setup lang="ts">
/**
 * 展示一条助手回答的检索详情（/rag 与 /eval 共用）。
 * 每次 knowledge_search 一块（默认展开）：主题色侧条 + 品牌色标题，Top1 命中高亮；
 * 命中按 rank 展示路径、向量相似度与 rerank 分数（带分数条）；长摘录默认显示 4 行，可展开全文。
 */
import { ref } from 'vue'
import type { KnowledgeRetrievalDetail, KnowledgeRetrievalHit } from '@/shared/types/api.types'

defineProps<{
  calls: KnowledgeRetrievalDetail[]
}>()

/** 每条命中的摘录是否已展开：key 为调用 + 命中位置。 */
const expandedExcerpts = ref<Record<string, boolean>>({})

function hitKey(call: KnowledgeRetrievalDetail, callIndex: number, hit: KnowledgeRetrievalHit): string {
  return `${call.runId || 'live'}-${call.callNo}-${callIndex}-${hit.rank}-${hit.chunkId}`
}

function isExpanded(key: string): boolean {
  return expandedExcerpts.value[key] === true
}

function toggleExcerpt(key: string) {
  expandedExcerpts.value = {
    ...expandedExcerpts.value,
    [key]: !expandedExcerpts.value[key],
  }
}

/** 短摘录不折叠；超过约 4 行再给「展开完整摘录」。 */
function isLong(content: string | null | undefined): boolean {
  if (!content) {
    return false
  }
  return content.length > 140 || content.split('\n').length > 4
}

function fmtScore(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) {
    return '—'
  }
  return value.toFixed(3)
}

/** 分数条宽度：分数按 0~1 处理，越界夹到 0~100%。 */
function scoreWidth(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) {
    return '0%'
  }
  return `${Math.max(0, Math.min(1, value)) * 100}%`
}

function pathsLabel(hit: KnowledgeRetrievalHit): string {
  const paths = hit.paths || []
  if (paths.includes('vector') && paths.includes('fulltext')) {
    return '向量 + 全文'
  }
  if (paths.includes('vector')) {
    return '向量'
  }
  if (paths.includes('fulltext')) {
    return '全文'
  }
  return '—'
}

function pathDotClass(hit: KnowledgeRetrievalHit): string {
  const paths = hit.paths || []
  if (paths.includes('vector') && paths.includes('fulltext')) {
    return 'bg-emerald-500'
  }
  if (paths.includes('vector')) {
    return 'bg-sky-500'
  }
  if (paths.includes('fulltext')) {
    return 'bg-teal-500'
  }
  return 'bg-slate-300'
}

function titleOf(hit: KnowledgeRetrievalHit): string {
  return hit.titleHint && hit.titleHint.trim() ? hit.titleHint : hit.docId
}
</script>

<template>
  <div class="space-y-2.5">
    <section
      v-for="(call, callIndex) in calls"
      :key="`${call.runId || 'live'}-${call.callNo}-${callIndex}`"
      class="relative overflow-hidden rounded-xl border border-[var(--color-border)] bg-[var(--color-surface-card)] shadow-sm"
    >
      <!-- 主题色侧条：让检索详情一眼区别于回答气泡。 -->
      <span class="absolute inset-y-0 left-0 w-1 bg-[var(--color-brand-primary)]" aria-hidden="true" />

      <header class="pl-4 pr-3 py-2.5 bg-[var(--color-surface-muted)] border-b border-[var(--color-border)]">
        <div class="flex flex-wrap items-center gap-2">
          <span
            class="inline-flex items-center gap-1.5 rounded-full bg-[var(--color-brand-primary)] px-2.5 py-1 text-[11px] font-semibold tracking-wide text-white shadow-sm"
          >
            <svg
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2.2"
              stroke-linecap="round"
              class="h-3 w-3"
              aria-hidden="true"
            >
              <circle cx="11" cy="11" r="7" />
              <path d="m20 20-3.5-3.5" />
            </svg>
            检索详情
          </span>
          <span class="text-[11px] font-medium text-[var(--color-text-muted)]">
            第 {{ call.callNo || 1 }} 次调用
          </span>
          <span class="ml-auto inline-flex flex-wrap items-center gap-1.5 text-[11px] text-[var(--color-text-muted)]">
            <span class="inline-flex items-center gap-1 rounded-full border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-2 py-0.5 tabular-nums">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="h-3 w-3" aria-hidden="true">
                <circle cx="12" cy="12" r="9" />
                <path d="M12 7v5l3 2" />
              </svg>
              {{ call.elapsedMs }} ms
            </span>
            <span class="rounded-full border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-2 py-0.5">
              命中 {{ call.hits?.length ?? 0 }} 条
            </span>
          </span>
        </div>
        <p class="mt-1.5 text-xs leading-relaxed text-[var(--color-text-main)]">
          <span class="text-[var(--color-text-muted)]">查询</span>
          <span class="mx-1 font-semibold text-[var(--color-brand-primary)]">“{{ call.query || '（空）' }}”</span>
          <span
            v-if="call.degraded"
            class="ml-1.5 inline-flex items-center gap-1 rounded-md bg-amber-100 px-1.5 py-0.5 text-[11px] font-medium text-amber-800"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" class="h-3 w-3" aria-hidden="true">
              <path d="M12 9v4m0 4h.01M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0Z" />
            </svg>
            已降级：向量路不可用，仅全文
          </span>
        </p>
      </header>

      <div class="p-3">
        <p
          v-if="!call.hits || call.hits.length === 0"
          class="rounded-lg border border-dashed border-[var(--color-border-strong)] px-3 py-3 text-center text-xs text-[var(--color-text-muted)]"
        >
          本次没有命中任何切块。
        </p>

        <ol v-else class="space-y-2.5">
          <li
            v-for="hit in call.hits"
            :key="`${hit.chunkId}-${hit.rank}`"
            class="rounded-lg border bg-[var(--color-surface-bg)] transition-colors"
            :class="hit.rank === 1
              ? 'border-[var(--color-brand-primary)]'
              : 'border-[var(--color-border)]'"
          >
            <div class="flex items-start gap-2.5 px-3 pt-2.5">
              <!-- 排名徽标：Top1 用品牌色实心，其余用描边。 -->
              <span
                class="mt-0.5 inline-flex h-6 min-w-[1.9rem] shrink-0 items-center justify-center rounded-full px-1.5 font-mono text-[11px] font-bold"
                :class="hit.rank === 1
                  ? 'bg-[var(--color-brand-primary)] text-white shadow-sm'
                  : 'border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] text-[var(--color-text-muted)]'"
              >
                #{{ hit.rank }}
              </span>

              <div class="min-w-0 flex-1">
                <div class="flex flex-wrap items-center gap-x-2 gap-y-0.5">
                  <span class="text-[13px] font-semibold leading-snug text-[var(--color-text-main)]">
                    {{ titleOf(hit) }}
                  </span>
                  <span
                    v-if="hit.rank === 1"
                    class="rounded bg-[var(--color-surface-card)] px-1.5 py-0.5 text-[10px] font-semibold tracking-wide text-[var(--color-brand-primary)] ring-1 ring-inset ring-[var(--color-brand-primary)]"
                  >
                    TOP 1
                  </span>
                  <span class="font-mono text-[11px] text-[var(--color-text-muted)]">
                    {{ hit.docId }} · v{{ hit.version }} · 块 {{ hit.chunkIndex }}
                  </span>
                </div>

                <div class="mt-1.5 flex flex-wrap items-center gap-1.5 text-[11px]">
                  <!-- 命中路径 -->
                  <span
                    class="inline-flex items-center gap-1.5 rounded-md border border-[var(--color-border)] bg-[var(--color-surface-card)] px-1.5 py-0.5 text-[var(--color-text-muted)]"
                  >
                    <span class="h-1.5 w-1.5 rounded-full" :class="pathDotClass(hit)" aria-hidden="true" />
                    路径：{{ pathsLabel(hit) }}
                  </span>

                  <!-- 向量相似度：青色系 + 分数条 -->
                  <span
                    class="inline-flex items-center gap-1.5 rounded-md border px-1.5 py-0.5 tabular-nums"
                    :class="hit.vectorScore == null
                      ? 'border-[var(--color-border)] bg-[var(--color-surface-card)] text-[var(--color-text-muted)]'
                      : 'border-sky-200 bg-sky-50 text-sky-700'"
                  >
                    <span class="font-medium">向量相似度</span>
                    <span class="font-mono font-semibold">{{ fmtScore(hit.vectorScore) }}</span>
                    <span
                      v-if="hit.vectorScore != null"
                      class="inline-block h-1 w-10 overflow-hidden rounded-full bg-sky-100"
                      aria-hidden="true"
                    >
                      <span class="block h-full rounded-full bg-sky-500" :style="{ width: scoreWidth(hit.vectorScore) }" />
                    </span>
                  </span>

                  <!-- rerank 分数：琥珀色系 + 分数条 -->
                  <span
                    class="inline-flex items-center gap-1.5 rounded-md border px-1.5 py-0.5 tabular-nums"
                    :class="hit.rerankScore == null
                      ? 'border-[var(--color-border)] bg-[var(--color-surface-card)] text-[var(--color-text-muted)]'
                      : 'border-amber-200 bg-amber-50 text-amber-800'"
                  >
                    <span class="font-medium">rerank</span>
                    <span class="font-mono font-semibold">{{ fmtScore(hit.rerankScore) }}</span>
                    <span
                      v-if="hit.rerankScore != null"
                      class="inline-block h-1 w-10 overflow-hidden rounded-full bg-amber-100"
                      aria-hidden="true"
                    >
                      <span class="block h-full rounded-full bg-amber-500" :style="{ width: scoreWidth(hit.rerankScore) }" />
                    </span>
                  </span>
                </div>
              </div>
            </div>

            <!-- 切块摘录：放在浅色底托里；长文默认 4 行，可展开全文。 -->
            <div class="px-3 pb-2.5 pt-2">
              <div class="relative rounded-md border border-[var(--color-border)] bg-[var(--color-surface-card)] px-2.5 py-2">
                <p
                  class="whitespace-pre-wrap break-words text-xs leading-relaxed text-[var(--color-text-main)]"
                  :class="isLong(hit.content) && !isExpanded(hitKey(call, callIndex, hit)) ? 'retrieval-excerpt-collapsed' : ''"
                >{{ hit.content }}</p>
                <div
                  v-if="isLong(hit.content) && !isExpanded(hitKey(call, callIndex, hit))"
                  class="pointer-events-none absolute inset-x-0 bottom-0 h-7 rounded-b-md bg-gradient-to-t from-[var(--color-surface-card)] to-transparent"
                  aria-hidden="true"
                />
              </div>
              <button
                v-if="isLong(hit.content)"
                type="button"
                class="mt-1 inline-flex items-center gap-1 rounded text-[11px] font-medium text-[var(--color-brand-primary)] hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
                :aria-expanded="isExpanded(hitKey(call, callIndex, hit))"
                @click="toggleExcerpt(hitKey(call, callIndex, hit))"
              >
                {{ isExpanded(hitKey(call, callIndex, hit)) ? '收起摘录' : '展开完整摘录' }}
                <svg
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2"
                  stroke-linecap="round"
                  class="h-3 w-3 transition-transform"
                  :class="isExpanded(hitKey(call, callIndex, hit)) ? 'rotate-180' : ''"
                  aria-hidden="true"
                >
                  <path d="m6 9 6 6 6-6" />
                </svg>
              </button>
            </div>
          </li>
        </ol>
      </div>
    </section>
  </div>
</template>

<style scoped>
.retrieval-excerpt-collapsed {
  display: -webkit-box;
  -webkit-line-clamp: 4;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
</style>
