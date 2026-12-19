<script setup lang="ts">
/**
 * 一篇文档。右侧目录和提问都滚到对应标题；正文里的同仓链接由渲染器替换。
 */
import { fetchDocsPage } from '@/shared/api/docs-api'
import { ApiBusinessError } from '@/shared/api/http'
import type { DocsPage } from '@/shared/types/api.types'
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import DocsAskPanel from './DocsAskPanel.vue'
import DocsMarkdown from './DocsMarkdown.vue'
import { topicLabel } from './topics'

const route = useRoute()
const page = ref<DocsPage | null>(null)
const loading = ref(false)
const error = ref('')

const docId = computed(() => {
  const value = route.params.id
  return typeof value === 'string' ? value : ''
})

const indexedAt = computed(() => formatIndexedAt(page.value?.updatedAt))

/** 索引时间给阅读页看「同步到哪」。空值说明这一行还没写过时间。 */
function formatIndexedAt(value: string | null | undefined): string {
  if (!value) {
    return '尚未同步'
  }
  const text = value.replace('T', ' ')
  return text.length >= 16 ? text.slice(0, 16) : text
}

/** 私有和没有是同一种结果。索引没装上单独说明。 */
function readable(cause: unknown): string {
  if (cause instanceof ApiBusinessError && cause.code === 'NOT_FOUND') {
    return '这篇文档不存在'
  }
  if (cause instanceof ApiBusinessError && cause.code === 'UNAVAILABLE') {
    return '文档索引暂不可用'
  }
  const message = cause instanceof Error ? cause.message : '加载失败'
  if (message.includes('unavailable') || (cause instanceof Error && message.includes('503'))) {
    return '文档索引暂不可用'
  }
  return message
}

/** 打开一篇。id 变了就重拉，避免从目录点进下一篇还留着上一篇。 */
async function load(id: string) {
  if (!id) {
    page.value = null
    error.value = '这篇文档不存在'
    return
  }
  loading.value = true
  error.value = ''
  page.value = null
  try {
    page.value = await fetchDocsPage(id)
    await nextTick()
    const hash = route.hash.startsWith('#') ? decodeAnchor(route.hash) : ''
    if (hash) {
      jump(hash)
    }
  } catch (cause) {
    page.value = null
    error.value = readable(cause)
  } finally {
    loading.value = false
  }
}

/** 目录点在文章容器里滚，不靠整页滚动。标题 id 与目录锚点一致。 */
function jump(anchor: string) {
  const node = document.getElementById(anchor)
  node?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

/** 路由 hash 可能被编码过；解码失败时保留原串，避免打开文档时报错。 */
function decodeAnchor(hash: string): string {
  const raw = hash.startsWith('#') ? hash.slice(1) : hash
  try {
    return decodeURIComponent(raw)
  } catch {
    return raw
  }
}

watch(docId, (id) => {
  void load(id)
}, { immediate: true })
</script>

<template>
  <div class="h-full min-h-0 flex flex-col bg-[var(--color-surface-bg)]">
    <header class="shrink-0 border-b border-[var(--color-border)] bg-[var(--color-surface-card)] px-4 py-3 sm:px-6">
      <nav class="flex flex-wrap items-center gap-1 text-xs text-[var(--color-text-muted)]" aria-label="面包屑">
        <RouterLink
          to="/docs"
          class="rounded-md px-1.5 py-0.5 transition-colors hover:bg-[var(--color-surface-muted)] hover:text-[var(--color-text-main)]"
        >
          文档
        </RouterLink>
        <span class="opacity-50">/</span>
        <RouterLink
          v-if="page"
          :to="`/docs/${page.topic}`"
          class="rounded-md px-1.5 py-0.5 transition-colors hover:bg-[var(--color-surface-muted)] hover:text-[var(--color-text-main)]"
        >
          {{ topicLabel(page.topic) }}
        </RouterLink>
        <template v-if="page">
          <span class="opacity-50">/</span>
          <span class="max-w-[min(60vw,28rem)] truncate font-medium text-[var(--color-text-main)]">
            {{ page.title }}
          </span>
        </template>
      </nav>
    </header>

    <div v-if="loading" class="flex flex-1 items-center justify-center px-6 text-sm text-[var(--color-text-muted)]">
      正在打开文档…
    </div>
    <div v-else-if="error" class="flex flex-1 items-start justify-center px-6 py-10">
      <p class="rounded-2xl border border-[var(--color-border)] bg-[var(--color-surface-card)] px-5 py-4 text-sm text-[var(--color-danger)]">
        {{ error }}
      </p>
    </div>

    <div v-else-if="page" class="min-h-0 flex-1 overflow-auto lg:flex lg:overflow-hidden">
      <article class="min-w-0 px-3 py-4 sm:px-6 sm:py-6 lg:flex-1 lg:overflow-auto lg:px-8 lg:py-7">
        <div class="mx-auto max-w-3xl">
          <div
            class="rounded-2xl border border-[var(--color-border)] bg-[var(--color-surface-card)] px-5 py-6 shadow-[0_1px_3px_rgba(15,23,42,0.04)] sm:px-9 sm:py-9"
          >
            <header class="mb-7 border-b border-[var(--color-border)] pb-5">
              <div class="mb-2.5 flex flex-wrap items-center gap-2 text-xs">
                <span class="rounded-full bg-[color-mix(in_srgb,var(--color-brand-primary)_10%,transparent)] px-2.5 py-0.5 font-medium text-[var(--color-brand-primary)]">
                  {{ topicLabel(page.topic) }}
                </span>
                <span class="text-[var(--color-text-muted)]">同步于 {{ indexedAt }}</span>
              </div>
              <h1 class="text-2xl font-semibold leading-snug tracking-tight text-[var(--color-text-main)] sm:text-[1.7rem]">
                {{ page.title }}
              </h1>
            </header>
            <DocsMarkdown :source="page.markdown" :links="page.links" :toc="page.toc" />
          </div>
        </div>
      </article>

      <aside
        class="flex w-full shrink-0 flex-col gap-4 border-t border-[var(--color-border)] px-4 py-5 lg:w-[22rem] lg:overflow-auto lg:border-l lg:border-t-0 lg:px-5 lg:py-7 xl:w-[24rem]"
        aria-label="目录和提问"
      >
        <nav
          class="hidden flex-col gap-0.5 rounded-2xl border border-[var(--color-border)] bg-[var(--color-surface-card)] p-3.5 lg:flex"
          aria-label="目录"
        >
          <div class="mb-1.5 flex items-center justify-between px-1">
            <p class="text-[11px] font-semibold uppercase tracking-wider text-[var(--color-text-muted)]">目录</p>
            <span v-if="page.toc.length" class="text-[11px] text-[var(--color-text-muted)]">{{ page.toc.length }} 节</span>
          </div>
          <p v-if="page.toc.length === 0" class="px-1 text-xs text-[var(--color-text-muted)]">这篇没有小节。</p>
          <a
            v-for="entry in page.toc"
            :key="entry.anchor"
            :href="`#${encodeURIComponent(entry.anchor)}`"
            class="rounded-lg border-l-2 border-transparent px-2.5 py-1.5 text-[13px] leading-snug text-[var(--color-text-muted)] transition-colors hover:border-[var(--color-brand-primary)] hover:bg-[var(--color-surface-bg)] hover:text-[var(--color-text-main)]"
            @click.prevent="jump(entry.anchor)"
          >
            {{ entry.heading }}
          </a>
        </nav>
        <DocsAskPanel :doc-id="docId" @jump="jump" />
      </aside>
    </div>
  </div>
</template>
