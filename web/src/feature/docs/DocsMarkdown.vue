<script setup lang="ts">
/**
 * 文档正文。标题 id 和文档链接都来自服务端算好的目录与替换表，这里只渲染。
 */
import type { DocsResolvedLink, DocsTocEntry } from '@/shared/types/api.types'
import { computed } from 'vue'
import { renderDocsMarkdown } from './renderDocsMarkdown'

const props = defineProps<{
  source: string
  links?: DocsResolvedLink[]
  toc?: DocsTocEntry[]
}>()

const html = computed(() => renderDocsMarkdown(props.source, props.links, props.toc))
</script>

<template>
  <div class="md-content docs-md break-words" v-html="html" />
</template>

<style scoped>
.docs-md {
  font-size: 0.95rem;
  line-height: 1.85;
  color: var(--color-text-main);
}

.docs-md :deep(h1),
.docs-md :deep(h2),
.docs-md :deep(h3),
.docs-md :deep(h4) {
  color: var(--color-text-main);
  font-weight: 650;
  line-height: 1.4;
  scroll-margin-top: 1rem;
}

.docs-md :deep(h1) {
  font-size: 1.55rem;
  margin: 0 0 1rem;
  letter-spacing: -0.015em;
}

.docs-md :deep(h2) {
  font-size: 1.2rem;
  margin: 2rem 0 0.75rem;
  padding-bottom: 0.45rem;
  border-bottom: 1px solid var(--color-border);
}

.docs-md :deep(h3) {
  font-size: 1.05rem;
  margin: 1.5rem 0 0.5rem;
}

.docs-md :deep(h4) {
  font-size: 0.98rem;
  margin: 1.15rem 0 0.4rem;
}

.docs-md :deep(p) {
  margin: 0.8rem 0;
}

.docs-md :deep(strong) {
  font-weight: 650;
}

.docs-md :deep(ul),
.docs-md :deep(ol) {
  margin: 0.8rem 0;
  padding-left: 1.5rem;
}

.docs-md :deep(ul) {
  list-style: disc;
}

.docs-md :deep(ol) {
  list-style: decimal;
}

.docs-md :deep(li) {
  margin: 0.3rem 0;
}

.docs-md :deep(li > p) {
  margin: 0.25rem 0;
}

.docs-md :deep(ul ul) {
  list-style: circle;
}

.docs-md :deep(a) {
  color: var(--color-brand-primary);
  text-decoration: underline;
  text-underline-offset: 3px;
  transition: opacity 0.15s ease;
}

.docs-md :deep(a:hover) {
  opacity: 0.75;
}

.docs-md :deep(code) {
  font-family: ui-monospace, "Cascadia Code", Consolas, monospace;
  font-size: 0.85em;
  background: var(--color-code-bg);
  border: 1px solid var(--color-border);
  border-radius: 0.35rem;
  padding: 0.1em 0.35em;
}

.docs-md :deep(pre) {
  margin: 1rem 0;
  overflow-x: auto;
  background: color-mix(in srgb, var(--color-surface-muted) 62%, var(--color-surface-card));
  border: 1px solid var(--color-border);
  border-radius: 0.85rem;
  padding: 1rem 1.1rem;
  line-height: 1.65;
  font-size: 0.84rem;
}

.docs-md :deep(pre code) {
  background: transparent;
  border: 0;
  padding: 0;
  border-radius: 0;
  font-size: inherit;
}

.docs-md :deep(blockquote) {
  margin: 1.1rem 0;
  padding: 0.75rem 1rem;
  border-left: 3px solid var(--color-brand-primary);
  border-radius: 0 0.6rem 0.6rem 0;
  background: color-mix(in srgb, var(--color-brand-primary) 5%, var(--color-surface-bg));
  color: var(--color-text-muted);
}

.docs-md :deep(blockquote > :first-child) {
  margin-top: 0;
}

.docs-md :deep(blockquote > :last-child) {
  margin-bottom: 0;
}

.docs-md :deep(table) {
  display: block;
  width: 100%;
  margin: 1.1rem 0;
  overflow-x: auto;
  border-collapse: collapse;
  font-size: 0.88rem;
  line-height: 1.6;
}

.docs-md :deep(th),
.docs-md :deep(td) {
  padding: 0.55rem 0.75rem;
  border: 1px solid var(--color-border);
  text-align: left;
  vertical-align: top;
}

.docs-md :deep(th) {
  background: var(--color-surface-muted);
  font-weight: 600;
  white-space: nowrap;
}

.docs-md :deep(hr) {
  margin: 2rem 0;
  border: 0;
  border-top: 1px solid var(--color-border);
}

.docs-md :deep(img) {
  max-width: 100%;
  height: auto;
  border-radius: 0.75rem;
  border: 1px solid var(--color-border);
}
</style>
