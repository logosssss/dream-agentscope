<script setup lang="ts">
/**
 * 平台级知识库页：知识库新建/重命名/删除；选中库后可按标题搜索、按状态筛选、分页管理文档，
 * 支持查看全文、编辑（新版本）、新建、上传单文件、重试索引、删除。上限取服务端 /api/kb/limits。
 */
import {
  createKnowledgeBase,
  createKnowledgeDocument,
  deleteKnowledgeBase,
  deleteKnowledgeDocument,
  getKnowledgeBase,
  getKnowledgeDocumentContent,
  getKnowledgeLimits,
  listKnowledgeBases,
  listKnowledgeDocuments,
  renameKnowledgeBase,
  reindexKnowledgeDocument,
  uploadKnowledgeFile,
} from '@/shared/api/knowledge-api'
import { ApiBusinessError } from '@/shared/api/http'
import { clearSession, loadSession } from '@/shared/auth/session'
import type {
  KnowledgeBaseDetail,
  KnowledgeBaseItem,
  KnowledgeDocumentContent,
  KnowledgeDocumentItem,
  KnowledgeLimits,
} from '@/shared/types/api.types'
import { agentList } from '@/platform/registry'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

const router = useRouter()
const session = loadSession()

const rows = ref<KnowledgeBaseItem[]>([])
const loading = ref(false)
const error = ref('')
const name = ref('')
/** 归属 Agent：只列打了 knowledgeBase 标的（搭子 / 知识库问答），默认搭子。 */
const agentId = ref('companion-v1')
const creating = ref(false)

const expandedId = ref('')
const detail = ref<KnowledgeBaseDetail | null>(null)
const detailError = ref('')
const detailLoading = ref(false)
const documents = ref<KnowledgeDocumentItem[]>([])
const documentsError = ref('')
const documentsLoading = ref(false)
let detailSeq = 0

/** 文档工具条：标题搜索 / 状态筛选 / 分页都在前端完成（列表已按库全量拿到）。 */
const docSearch = ref('')
const docStatusFilter = ref('ALL')
const docPage = ref(1)
const PAGE_SIZE = 10

const limits = ref<KnowledgeLimits | null>(null)
const docFormError = ref('')
const uploadingDoc = ref(false)
const retryingDocId = ref('')
const deleteDocId = ref('')
const deletingDocId = ref('')
const confirmingBase = ref(false)
const deletingBase = ref(false)

/** 重命名知识库弹窗。 */
const renameTarget = ref<KnowledgeBaseItem | null>(null)
const renameName = ref('')
const renameError = ref('')
const renameBusy = ref(false)

/** 文档弹窗：查看 / 编辑 / 新建 / 上传 共用一套状态。 */
const docModalMode = ref<'' | 'view' | 'edit' | 'create' | 'upload'>('')
const docDetail = ref<KnowledgeDocumentContent | null>(null)
const docModalLoading = ref(false)
const docModalError = ref('')
const docModalTitle = ref('')
const docModalContent = ref('')
const uploadTitle = ref('')
const docSaving = ref(false)

const fileInput = ref<HTMLInputElement | null>(null)
let pollTimer: ReturnType<typeof setTimeout> | null = null
let pollLeft = 0

const POLL_MS = 3000
const POLL_LIMIT = 20

/** 与接入层多格式抽取器一致的扩展名。 */
const KNOWLEDGE_EXTENSIONS = new Set([
  'pdf', 'docx', 'xlsx', 'pptx', 'html', 'htm',
  'txt', 'md', 'markdown', 'csv', 'json', 'log', 'yml', 'yaml', 'xml',
])

/** 没有扩展名时按 MIME 兜底（与接入层一致）。 */
const KNOWLEDGE_MIMES = new Set([
  'application/pdf',
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  'application/vnd.openxmlformats-officedocument.presentationml.presentation',
  'text/html',
  'application/xhtml+xml',
])

const identity = computed(() => session?.displayName || '已登录')
const kbAgents = computed(() => agentList.filter((agent) => agent.knowledgeBase))

/** 选中库的文档统计（来自已加载的最新文档列表）。 */
const docStats = computed(() => {
  const total = documents.value.length
  const success = documents.value.filter((d) => d.status === 'SUCCESS').length
  const processing = documents.value.filter((d) => d.status === 'PENDING' || d.status === 'PROCESSING').length
  const failed = documents.value.filter((d) => d.status === 'FAILED').length
  return { total, success, processing, failed }
})

const filteredDocs = computed(() => {
  const keyword = docSearch.value.trim().toLowerCase()
  return documents.value.filter((doc) => {
    if (docStatusFilter.value === 'SUCCESS' && doc.status !== 'SUCCESS') return false
    if (docStatusFilter.value === 'PROCESSING' && doc.status !== 'PENDING' && doc.status !== 'PROCESSING') return false
    if (docStatusFilter.value === 'FAILED' && doc.status !== 'FAILED') return false
    if (!keyword) return true
    return ((doc.title || '') + ' ' + doc.docId).toLowerCase().includes(keyword)
  })
})

const pageCount = computed(() => Math.max(1, Math.ceil(filteredDocs.value.length / PAGE_SIZE)))
const pagedDocs = computed(() => {
  const page = Math.min(docPage.value, pageCount.value)
  return filteredDocs.value.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE)
})

watch([docSearch, docStatusFilter], () => {
  docPage.value = 1
})
watch(pageCount, (next) => {
  if (docPage.value > next) docPage.value = next
})

/** 上限字节转成可读的 MB；整 MB 不带小数；<=0 表示不限，返回空串。 */
function formatBytesLimit(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) {
    return ''
  }
  if (bytes % (1024 * 1024) === 0) {
    return `${bytes / (1024 * 1024)}MB`
  }
  return `${(bytes / (1024 * 1024)).toFixed(1)}MB`
}

/** 拉服务端当前生效的上限（Nacos 配置）。失败不挡上传，由后端拒绝兜底。 */
async function refreshLimits() {
  try {
    limits.value = await getKnowledgeLimits()
  } catch {
    limits.value = null
  }
}

/** 登录失效时清会话并回登录。 */
async function bounceIfAuth(message: string) {
  if (message.includes('重新登录')) {
    clearSession()
    await router.replace('/login')
  }
}

/** 把未知异常收成短消息。 */
function failureKind(error: unknown): string {
  const message = error instanceof Error ? error.message : '加载失败'
  if (message.includes('重新登录')) return 'auth'
  if (error instanceof ApiBusinessError && error.code === 'NOT_FOUND') return 'missing'
  if (message.includes('unavailable') || message.includes('503')) return '知识库暂不可用'
  return message
}

/** 刷新知识库列表；展开的库若还在就顺手刷新文档。 */
async function refresh() {
  loading.value = true
  error.value = ''
  try {
    rows.value = await listKnowledgeBases()
    if (expandedId.value) {
      if (!rows.value.some((row) => row.kbId === expandedId.value)) {
        collapseDetail()
      } else {
        await loadDocuments(expandedId.value)
      }
    }
  } catch (e) {
    const message = failureKind(e)
    error.value = message
    await bounceIfAuth(message)
  } finally {
    loading.value = false
  }
}

/** 拉当前展开库的文档列表（最新版）。 */
async function loadDocuments(kbId: string) {
  documentsLoading.value = true
  documentsError.value = ''
  try {
    const listed = await listKnowledgeDocuments(kbId)
    if (expandedId.value !== kbId) return
    documents.value = listed
    schedulePoll()
  } catch (e) {
    const message = failureKind(e)
    if (expandedId.value !== kbId) return
    if (message === 'missing') {
      collapseDetail()
      await refresh()
      return
    }
    documentsError.value = message
    await bounceIfAuth(message)
  } finally {
    documentsLoading.value = false
  }
}

/** 展开或收起一个库。展开时重置工具条并拉详情与文档。 */
async function toggleDetail(row: KnowledgeBaseItem) {
  if (expandedId.value === row.kbId) {
    collapseDetail()
    return
  }
  stopPoll()
  expandedId.value = row.kbId
  detail.value = null
  detailError.value = ''
  documents.value = []
  documentsError.value = ''
  docFormError.value = ''
  docSearch.value = ''
  docStatusFilter.value = 'ALL'
  docPage.value = 1
  deleteDocId.value = ''
  confirmingBase.value = false
  const seq = ++detailSeq
  detailLoading.value = true
  try {
    const loaded = await getKnowledgeBase(row.kbId)
    if (seq === detailSeq) detail.value = loaded
  } catch (e) {
    if (seq === detailSeq) {
      detailError.value = failureKind(e)
      await bounceIfAuth(detailError.value)
    }
  } finally {
    if (seq === detailSeq) detailLoading.value = false
  }
  await loadDocuments(row.kbId)
}

/** 收起当前展开的库。 */
function collapseDetail() {
  stopPoll()
  detailSeq += 1
  expandedId.value = ''
  detail.value = null
  detailError.value = ''
  documents.value = []
  documentsError.value = ''
  deleteDocId.value = ''
  confirmingBase.value = false
}

/** 新建知识库。 */
async function onCreate() {
  const nextName = name.value.trim()
  if (!nextName || creating.value) {
    if (!nextName) error.value = '请填写库名'
    return
  }
  if (nextName.length > 128) {
    error.value = '库名不能超过 128 字'
    return
  }
  creating.value = true
  error.value = ''
  try {
    const saved = await createKnowledgeBase(nextName, agentId.value)
    name.value = ''
    rows.value = [saved, ...rows.value.filter((row) => row.kbId !== saved.kbId)]
  } catch (e) {
    const message = failureKind(e)
    error.value = message
    await bounceIfAuth(message)
  } finally {
    creating.value = false
  }
}

/** 打开重命名弹窗。 */
function openRename(row: KnowledgeBaseItem) {
  renameTarget.value = row
  renameName.value = row.name
  renameError.value = ''
  renameBusy.value = false
}

function closeRename() {
  if (renameBusy.value) return
  renameTarget.value = null
  renameError.value = ''
}

async function submitRename() {
  const target = renameTarget.value
  const next = renameName.value.trim()
  if (!target || renameBusy.value) return
  if (!next) {
    renameError.value = '请填写库名'
    return
  }
  if (next.length > 128) {
    renameError.value = '库名不能超过 128 字'
    return
  }
  renameBusy.value = true
  renameError.value = ''
  try {
    const saved = await renameKnowledgeBase(target.kbId, next)
    rows.value = rows.value.map((row) => (row.kbId === saved.kbId ? { ...row, name: saved.name } : row))
    if (detail.value && detail.value.kbId === saved.kbId) {
      detail.value = { ...detail.value, name: saved.name }
    }
    renameTarget.value = null
  } catch (e) {
    const message = failureKind(e)
    renameError.value = message
    await bounceIfAuth(message)
    if (renameError.value === 'missing') {
      renameTarget.value = null
      collapseDetail()
      await refresh()
    }
  } finally {
    renameBusy.value = false
  }
}

/** 删除当前展开的库（先确认）。 */
function askDeleteBase() {
  if (uploadingDoc.value || retryingDocId.value || deletingDocId.value || deletingBase.value) return
  confirmingBase.value = true
}

function cancelDeleteBase() {
  confirmingBase.value = false
}

async function confirmDeleteBase(row: KnowledgeBaseItem) {
  if (deletingBase.value || uploadingDoc.value) return
  deletingBase.value = true
  docFormError.value = ''
  try {
    await deleteKnowledgeBase(row.kbId)
    collapseDetail()
    await refresh()
  } catch (e) {
    const kind = failureKind(e)
    if (kind === 'missing' || kind === 'auth') {
      confirmAbortBase(kind)
      return
    }
    docFormError.value = kind
  } finally {
    deletingBase.value = false
  }
}

function confirmAbortBase(kind: string) {
  confirmingBase.value = false
  if (kind === 'auth') {
    void router.replace('/login')
    return
  }
  collapseDetail()
  void refresh()
}

/** 文档状态短标签与配色。 */
function statusLabel(status: string): string {
  if (status === 'PENDING') return '待索引'
  if (status === 'PROCESSING') return '索引中'
  if (status === 'SUCCESS') return '已索引'
  if (status === 'FAILED') return '失败'
  if (status === 'ARCHIVED') return '已归档'
  return status
}

function statusClass(status: string): string {
  if (status === 'SUCCESS') return 'bg-emerald-100 text-emerald-700'
  if (status === 'FAILED') return 'bg-red-100 text-red-700'
  if (status === 'PENDING' || status === 'PROCESSING') return 'bg-amber-100 text-amber-800'
  return 'bg-slate-100 text-slate-600'
}

function fileExtension(fileName: string): string {
  const base = fileName.split(/[/\\]/).pop() || ''
  const dot = base.lastIndexOf('.')
  return dot > 0 ? base.slice(dot + 1).toLowerCase() : ''
}

/** 扩展名在白名单里，或浏览器 MIME 可识别为已支持格式（Office 的 file.type 常为空）。 */
function isAcceptedFile(file: File): boolean {
  if (KNOWLEDGE_EXTENSIONS.has(fileExtension(file.name))) return true
  const mime = (file.type || '').toLowerCase()
  return KNOWLEDGE_MIMES.has(mime) || mime.startsWith('text/')
}

/** 把服务端的文件拒绝说成中文。其它文案原样留下。 */
function fileErrorMessage(message: string): string {
  if (message.includes('unsupported file type') || message.includes('only plain text')) {
    return '不支持的文件格式'
  }
  if (message.includes('content exceeds')) {
    const limit = limits.value?.maxContentBytes ?? 0
    return limit > 0 ? `正文不能超过 ${formatBytesLimit(limit)}` : '正文超过大小上限'
  }
  if (message.includes('file exceeds upload size limit')) {
    const limit = limits.value?.maxFileBytes ?? 0
    return limit > 0 ? `文件不能超过 ${formatBytesLimit(limit)}` : '文件超过大小上限'
  }
  if (message.includes('document parse failed')) return '文件无法解析（可能已损坏或加密）'
  if (message.includes('no extractable text')) return '未抽取到文本（可能是扫描件或空文档，不支持 OCR）'
  if (message.includes('binary file is not accepted')) return '不能上传二进制文件'
  if (message.includes('blank') || message.includes('empty')) return '文件是空的'
  return message
}

// ------------------------------------------------------------ 文档弹窗动作

function resetDocModal() {
  docModalMode.value = ''
  docDetail.value = null
  docModalError.value = ''
  docModalTitle.value = ''
  docModalContent.value = ''
  uploadTitle.value = ''
  docModalLoading.value = false
  docSaving.value = false
}

function closeDocModal() {
  if (docSaving.value || uploadingDoc.value) return
  resetDocModal()
}

async function loadDocContent(doc: KnowledgeDocumentItem, mode: 'view' | 'edit') {
  docModalMode.value = mode
  docModalLoading.value = true
  docModalError.value = ''
  docDetail.value = null
  try {
    const content = await getKnowledgeDocumentContent(doc.docId)
    docDetail.value = content
    docModalTitle.value = content.title || ''
    docModalContent.value = content.content || ''
  } catch (e) {
    const message = failureKind(e)
    docModalError.value = fileErrorMessage(message)
    await bounceIfAuth(message)
  } finally {
    docModalLoading.value = false
  }
}

function openViewDoc(doc: KnowledgeDocumentItem) {
  void loadDocContent(doc, 'view')
}

function openEditDoc(doc: KnowledgeDocumentItem) {
  void loadDocContent(doc, 'edit')
}

function openCreateDoc() {
  resetDocModal()
  docModalMode.value = 'create'
}

function openUploadDoc() {
  resetDocModal()
  docModalMode.value = 'upload'
}

/** 打开隐藏的文件选择器（挂在页根，不能放进 v-for）。 */
function pickFile() {
  fileInput.value?.click()
}

/** 选中文件后立即上传（单文件）；标题框有字就当作标题。 */
async function onFile(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  const kbId = expandedId.value
  if (!file || !kbId || uploadingDoc.value) return
  if (file.size === 0) {
    docModalError.value = '文件是空的'
    return
  }
  await refreshLimits()
  const fileLimit = limits.value?.maxFileBytes ?? 0
  if (fileLimit > 0 && file.size > fileLimit) {
    docModalError.value = `文件不能超过 ${formatBytesLimit(fileLimit)}`
    return
  }
  if (!isAcceptedFile(file)) {
    docModalError.value = '不支持的文件格式'
    return
  }
  uploadingDoc.value = true
  docModalError.value = ''
  try {
    await uploadKnowledgeFile(kbId, file, uploadTitle.value || undefined)
    if (expandedId.value !== kbId) return
    resetDocModal()
    docFormError.value = ''
    await loadDocuments(kbId)
  } catch (e) {
    const kind = failureKind(e)
    if (kind === 'missing') {
      resetDocModal()
      collapseDetail()
      await refresh()
      return
    }
    if (kind === 'auth') {
      clearSession()
      await router.replace('/login')
      return
    }
    docModalError.value = fileErrorMessage(kind)
  } finally {
    uploadingDoc.value = false
  }
}

/** 保存新建 / 编辑的正文或标题。编辑时带 docId → 服务端生成新版本并重新索引。 */
async function saveDoc() {
  const kbId = expandedId.value
  const mode = docModalMode.value
  if (!kbId || (mode !== 'create' && mode !== 'edit') || docSaving.value) return
  const title = docModalTitle.value.trim()
  const content = docModalContent.value.trim()
  if (!content) {
    docModalError.value = '请填写正文'
    return
  }
  if (title.length > 255) {
    docModalError.value = '标题不能超过 255 字'
    return
  }
  await refreshLimits()
  const contentLimit = limits.value?.maxContentBytes ?? 0
  if (contentLimit > 0 && new TextEncoder().encode(content).length > contentLimit) {
    docModalError.value = `正文不能超过 ${formatBytesLimit(contentLimit)}`
    return
  }
  docSaving.value = true
  docModalError.value = ''
  try {
    const docId = mode === 'edit' ? docDetail.value?.docId : undefined
    await createKnowledgeDocument(kbId, title, content, docId)
    if (expandedId.value !== kbId) return
    resetDocModal()
    docFormError.value = ''
    await loadDocuments(kbId)
  } catch (e) {
    const kind = failureKind(e)
    if (kind === 'missing') {
      resetDocModal()
      collapseDetail()
      await refresh()
      return
    }
    if (kind === 'auth') {
      clearSession()
      await router.replace('/login')
      return
    }
    docModalError.value = fileErrorMessage(kind)
  } finally {
    docSaving.value = false
  }
}

// ------------------------------------------------------------ 文档行内操作

/** 待索引或索引中才继续看。成功、失败、归档不再请求。 */
function needsPoll(items: KnowledgeDocumentItem[]): boolean {
  return items.some((doc) => doc.status === 'PENDING' || doc.status === 'PROCESSING')
}

function stopPoll() {
  if (pollTimer != null) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
  pollLeft = 0
}

/** 展开的库里还有未完成索引时，隔几秒重拉文档列表。 */
function schedulePoll() {
  stopPoll()
  const kbId = expandedId.value
  if (!kbId || !needsPoll(documents.value)) return
  pollLeft = POLL_LIMIT
  const tick = async () => {
    pollTimer = null
    if (expandedId.value !== kbId || pollLeft <= 0 || !needsPoll(documents.value)) return
    pollLeft -= 1
    try {
      const listed = await listKnowledgeDocuments(kbId)
      if (expandedId.value !== kbId) return
      documents.value = listed
    } catch (e) {
      const kind = failureKind(e)
      if (kind === 'missing') {
        collapseDetail()
        await refresh()
        return
      }
      if (kind === 'auth') {
        clearSession()
        await router.replace('/login')
        return
      }
    }
    if (expandedId.value === kbId && pollLeft > 0 && needsPoll(documents.value)) {
      pollTimer = setTimeout(() => {
        void tick()
      }, POLL_MS)
    }
  }
  pollTimer = setTimeout(() => {
    void tick()
  }, POLL_MS)
}

async function onRetry(doc: KnowledgeDocumentItem) {
  if (retryingDocId.value || uploadingDoc.value) return
  if (doc.status !== 'PENDING' && doc.status !== 'FAILED') return
  const kbId = expandedId.value
  if (!kbId) return
  retryingDocId.value = doc.docId
  docFormError.value = ''
  try {
    await reindexKnowledgeDocument(doc.docId, doc.version)
    if (expandedId.value !== kbId) return
    await loadDocuments(kbId)
  } catch (e) {
    const kind = failureKind(e)
    if (kind === 'missing' || kind === 'auth') {
      confirmAbortBase(kind)
      return
    }
    docFormError.value = kind.includes('not retryable') ? '这份文档现在不能重试' : kind
  } finally {
    retryingDocId.value = ''
  }
}

function askDelete(doc: KnowledgeDocumentItem) {
  if (uploadingDoc.value || retryingDocId.value || deletingDocId.value) return
  deleteDocId.value = doc.docId
}

function cancelDelete() {
  deleteDocId.value = ''
}

async function confirmDelete(doc: KnowledgeDocumentItem) {
  if (deletingDocId.value || uploadingDoc.value) return
  const kbId = expandedId.value
  if (!kbId) return
  deletingDocId.value = doc.docId
  docFormError.value = ''
  try {
    await deleteKnowledgeDocument(doc.docId)
    if (expandedId.value !== kbId) return
    deleteDocId.value = ''
    await loadDocuments(kbId)
  } catch (e) {
    const kind = failureKind(e)
    if (kind === 'missing') {
      deleteDocId.value = ''
      await loadDocuments(kbId)
      return
    }
    if (kind === 'auth') {
      confirmAbortBase(kind)
      return
    }
    docFormError.value = kind
  } finally {
    deletingDocId.value = ''
  }
}

onMounted(() => {
  void refresh()
  void refreshLimits()
})

onBeforeUnmount(() => {
  stopPoll()
})
</script>

<template>
  <div class="h-full flex flex-col bg-[var(--color-surface-bg)]">
    <!-- 单例文件选择，挂在页根；上传目标用当前 expandedId。 -->
    <input
      ref="fileInput"
      type="file"
      class="hidden"
      accept=".pdf,.docx,.xlsx,.pptx,.html,.htm,.txt,.md,.markdown,.csv,.json,.log,.yml,.yaml,.xml,text/plain,text/html,text/markdown,application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,application/vnd.openxmlformats-officedocument.presentationml.presentation"
      @change="onFile"
    />
    <header
      class="shrink-0 border-b border-[var(--color-border)] bg-[var(--color-surface-card)] px-4 py-3 flex flex-wrap items-center gap-3"
    >
      <div class="min-w-0">
        <h1 class="text-lg font-semibold text-[var(--color-text-main)]">知识库管理</h1>
        <p class="text-xs text-[var(--color-text-muted)] truncate">{{ identity }}</p>
      </div>
      <form class="ml-auto flex flex-wrap gap-2" @submit.prevent="onCreate">
        <input
          v-model="name"
          maxlength="128"
          class="rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm text-[var(--color-text-main)] outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
          placeholder="库名"
          :disabled="creating"
        />
        <select
          v-model="agentId"
          class="rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-2 py-1.5 text-sm text-[var(--color-text-main)] outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
          aria-label="归属 Agent"
          :disabled="creating"
        >
          <option v-for="agent in kbAgents" :key="agent.id" :value="agent.id">
            {{ agent.name }}
          </option>
        </select>
        <button
          type="submit"
          class="rounded-lg bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50"
          :disabled="creating || loading"
        >
          {{ creating ? '建库中…' : '建库' }}
        </button>
        <button
          type="button"
          class="rounded-lg border border-[var(--color-border-strong)] px-3 py-1.5 text-sm hover:bg-[var(--color-surface-muted)] disabled:opacity-50"
          :disabled="loading"
          @click="refresh"
        >
          刷新
        </button>
      </form>
    </header>

    <div class="flex-1 overflow-auto p-4 space-y-3">
      <p class="text-xs text-[var(--color-text-muted)]">
        库会绑到所选的归属 Agent（默认搭子）；归属「知识库问答」的库只被 rag-v1 检索到。
        点一行展开文档：可写入正文或上传文件（PDF、DOCX、XLSX、PPTX、HTML 及文本文件），支持搜索、筛选、查看与编辑。
        <template v-if="limits">
          当前上限：单个文件 {{ formatBytesLimit(limits.maxFileBytes) || '不限' }}，正文
          {{ formatBytesLimit(limits.maxContentBytes) || '不限' }}。
        </template>
      </p>
      <p v-if="error" class="text-sm text-[var(--color-danger)]">{{ error }}</p>
      <p v-if="loading" class="text-sm text-[var(--color-text-muted)]">加载中…</p>

      <div class="overflow-x-auto bg-[var(--color-surface-card)] border border-[var(--color-border)] rounded-lg">
        <table class="w-full text-sm text-left">
          <thead class="bg-[var(--color-surface-muted)] text-[var(--color-text-muted)]">
            <tr>
              <th class="px-3 py-2 font-medium">名称</th>
              <th class="px-3 py-2 font-medium">Agent</th>
              <th class="px-3 py-2 font-medium">创建</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!loading && rows.length === 0">
              <td colspan="3" class="px-3 py-6 text-center text-[var(--color-text-muted)]">还没有知识库</td>
            </tr>
            <template v-for="row in rows" :key="row.kbId">
              <tr
                class="border-t border-[var(--color-border)] cursor-pointer"
                :class="expandedId === row.kbId ? 'bg-[var(--color-surface-muted)]' : ''"
                @click="toggleDetail(row)"
              >
                <td class="px-3 py-2">
                  <span class="block truncate max-w-xs">{{ row.name }}</span>
                  <span class="block font-mono text-xs text-[var(--color-text-muted)] truncate">
                    {{ row.kbId }}
                  </span>
                </td>
                <td class="px-3 py-2 font-mono text-xs">{{ row.agentId }}</td>
                <td class="px-3 py-2 text-xs text-[var(--color-text-muted)]">{{ row.createdAt || '' }}</td>
              </tr>
              <tr v-if="expandedId === row.kbId" class="border-t border-[var(--color-border)]">
                <td colspan="3" class="px-4 py-3 bg-[var(--color-surface-bg)]">
                  <p v-if="detailError" class="text-xs text-[var(--color-danger)]">{{ detailError }}</p>
                  <template v-else>
                    <div class="flex flex-wrap items-center gap-2 mb-3">
                      <span class="text-xs text-[var(--color-text-muted)]">
                        创建 {{ detail?.createdAt || row.createdAt || '' }}
                      </span>
                      <span class="text-xs rounded px-1.5 py-0.5 bg-[var(--color-surface-muted)]">
                        文档 {{ docStats.total }}
                      </span>
                      <span class="text-xs rounded px-1.5 py-0.5 bg-emerald-100 text-emerald-700">
                        已索引 {{ docStats.success }}
                      </span>
                      <span class="text-xs rounded px-1.5 py-0.5 bg-amber-100 text-amber-800">
                        处理中 {{ docStats.processing }}
                      </span>
                      <span class="text-xs rounded px-1.5 py-0.5 bg-red-100 text-red-700">
                        失败 {{ docStats.failed }}
                      </span>
                      <div class="ml-auto flex gap-2">
                        <button
                          type="button"
                          class="text-xs rounded-lg border border-[var(--color-border-strong)] px-2.5 py-1 hover:bg-[var(--color-surface-muted)] disabled:opacity-50"
                          :disabled="uploadingDoc || deletingBase"
                          @click.stop="openRename(row)"
                        >
                          重命名
                        </button>
                        <template v-if="!confirmingBase">
                          <button
                            type="button"
                            class="text-xs text-[var(--color-danger)] disabled:opacity-50"
                            :disabled="uploadingDoc || !!deletingDocId || deletingBase"
                            @click.stop="askDeleteBase"
                          >
                            删除库
                          </button>
                        </template>
                        <template v-else>
                          <span class="text-xs text-[var(--color-text-muted)]">删除库及全部文档？</span>
                          <button
                            type="button"
                            class="text-xs text-[var(--color-danger)] disabled:opacity-50"
                            :disabled="deletingBase"
                            @click.stop="confirmDeleteBase(row)"
                          >
                            {{ deletingBase ? '删除中…' : '确认' }}
                          </button>
                          <button type="button" class="text-xs" :disabled="deletingBase" @click.stop="cancelDeleteBase">
                            取消
                          </button>
                        </template>
                      </div>
                    </div>

                    <div class="flex flex-wrap items-center gap-2 mb-2">
                      <input
                        v-model="docSearch"
                        class="rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1 text-sm outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
                        placeholder="按标题搜索"
                      />
                      <select
                        v-model="docStatusFilter"
                        class="rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-2 py-1 text-sm outline-none"
                        aria-label="按状态筛选"
                      >
                        <option value="ALL">全部状态</option>
                        <option value="SUCCESS">已索引</option>
                        <option value="PROCESSING">待索引 / 索引中</option>
                        <option value="FAILED">失败</option>
                      </select>
                      <button
                        type="button"
                        class="rounded-lg border border-[var(--color-border-strong)] px-2.5 py-1 text-sm hover:bg-[var(--color-surface-muted)] disabled:opacity-50"
                        :disabled="documentsLoading"
                        @click="loadDocuments(row.kbId)"
                      >
                        刷新文档
                      </button>
                      <div class="ml-auto flex gap-2">
                        <button
                          type="button"
                          class="rounded-lg bg-[var(--color-brand-primary)] px-3 py-1 text-sm text-white disabled:opacity-50"
                          :disabled="uploadingDoc"
                          @click="openCreateDoc"
                        >
                          新建文档
                        </button>
                        <button
                          type="button"
                          class="rounded-lg border border-[var(--color-border-strong)] px-3 py-1 text-sm hover:bg-[var(--color-surface-muted)] disabled:opacity-50"
                          :disabled="uploadingDoc"
                          @click="openUploadDoc"
                        >
                          上传文件
                        </button>
                      </div>
                    </div>

                    <p v-if="documentsLoading" class="text-xs text-[var(--color-text-muted)]">文档加载中…</p>
                    <p v-if="documentsError" class="text-xs text-[var(--color-danger)]">{{ documentsError }}</p>
                    <p v-if="docFormError" class="text-xs text-[var(--color-danger)]">{{ docFormError }}</p>

                    <div class="overflow-x-auto border border-[var(--color-border)] rounded-lg bg-[var(--color-surface-card)]">
                      <table class="w-full text-sm text-left">
                        <thead class="bg-[var(--color-surface-muted)] text-[var(--color-text-muted)]">
                          <tr>
                            <th class="px-3 py-1.5 font-medium">标题</th>
                            <th class="px-3 py-1.5 font-medium">状态</th>
                            <th class="px-3 py-1.5 font-medium">版本</th>
                            <th class="px-3 py-1.5 font-medium">操作</th>
                          </tr>
                        </thead>
                        <tbody>
                          <tr v-if="!documentsLoading && filteredDocs.length === 0">
                            <td colspan="4" class="px-3 py-4 text-center text-xs text-[var(--color-text-muted)]">
                              {{ documents.length === 0 ? '还没有文档' : '没有符合条件的文档' }}
                            </td>
                          </tr>
                          <tr v-for="doc in pagedDocs" :key="doc.docId" class="border-t border-[var(--color-border)]">
                            <td class="px-3 py-1.5">
                              <span class="block truncate max-w-md">{{ doc.title || doc.docId }}</span>
                              <span class="block font-mono text-xs text-[var(--color-text-muted)]">{{ doc.docId }}</span>
                            </td>
                            <td class="px-3 py-1.5">
                              <span class="text-xs rounded px-1.5 py-0.5" :class="statusClass(doc.status)">
                                {{ statusLabel(doc.status) }}
                              </span>
                              <span v-if="doc.status === 'FAILED' && doc.errorMsg" class="block text-xs text-[var(--color-danger)] truncate max-w-xs" :title="doc.errorMsg">
                                {{ doc.errorMsg }}
                              </span>
                            </td>
                            <td class="px-3 py-1.5 text-xs text-[var(--color-text-muted)]">v{{ doc.version }}</td>
                            <td class="px-3 py-1.5">
                              <div class="flex flex-wrap items-center gap-2 text-xs">
                                <button type="button" class="text-[var(--color-brand-primary)] hover:underline" @click="openViewDoc(doc)">
                                  查看
                                </button>
                                <button
                                  type="button"
                                  class="text-[var(--color-brand-primary)] hover:underline disabled:opacity-50"
                                  :disabled="uploadingDoc || !!deletingDocId"
                                  @click="openEditDoc(doc)"
                                >
                                  编辑
                                </button>
                                <button
                                  v-if="doc.status === 'PENDING' || doc.status === 'FAILED'"
                                  type="button"
                                  class="text-[var(--color-brand-primary)] hover:underline disabled:opacity-50"
                                  :disabled="retryingDocId === doc.docId || uploadingDoc || deletingDocId === doc.docId"
                                  @click="onRetry(doc)"
                                >
                                  {{ retryingDocId === doc.docId ? '重试中…' : '重试' }}
                                </button>
                                <template v-if="deleteDocId === doc.docId">
                                  <span class="text-[var(--color-text-muted)]">删除全部版本？</span>
                                  <button
                                    type="button"
                                    class="text-[var(--color-danger)] disabled:opacity-50"
                                    :disabled="deletingDocId === doc.docId"
                                    @click="confirmDelete(doc)"
                                  >
                                    {{ deletingDocId === doc.docId ? '删除中…' : '确认' }}
                                  </button>
                                  <button type="button" :disabled="!!deletingDocId" @click="cancelDelete">取消</button>
                                </template>
                                <button
                                  v-else
                                  type="button"
                                  class="text-[var(--color-danger)] disabled:opacity-50"
                                  :disabled="uploadingDoc || retryingDocId === doc.docId || !!deletingDocId"
                                  @click="askDelete(doc)"
                                >
                                  删除
                                </button>
                              </div>
                            </td>
                          </tr>
                        </tbody>
                      </table>
                    </div>
                    <div v-if="filteredDocs.length > 0" class="flex items-center gap-2 mt-2 text-xs text-[var(--color-text-muted)]">
                      <span>共 {{ filteredDocs.length }} 条 · 第 {{ Math.min(docPage, pageCount) }} / {{ pageCount }} 页</span>
                      <button
                        type="button"
                        class="rounded border border-[var(--color-border-strong)] px-2 py-0.5 disabled:opacity-40"
                        :disabled="docPage <= 1"
                        @click="docPage -= 1"
                      >
                        上一页
                      </button>
                      <button
                        type="button"
                        class="rounded border border-[var(--color-border-strong)] px-2 py-0.5 disabled:opacity-40"
                        :disabled="docPage >= pageCount"
                        @click="docPage += 1"
                      >
                        下一页
                      </button>
                    </div>
                  </template>
                </td>
              </tr>
            </template>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 文档弹窗：查看 / 编辑 / 新建 / 上传 -->
    <div v-if="docModalMode" class="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4" @click.self="closeDocModal">
      <div class="w-full max-w-2xl max-h-[88vh] overflow-auto rounded-xl bg-[var(--color-surface-card)] border border-[var(--color-border)] p-4 space-y-3">
        <div class="flex items-center justify-between gap-3">
          <h2 class="text-base font-semibold text-[var(--color-text-main)]">
            <template v-if="docModalMode === 'view'">查看文档</template>
            <template v-else-if="docModalMode === 'edit'">编辑文档（保存为新版本）</template>
            <template v-else-if="docModalMode === 'create'">新建文档</template>
            <template v-else>上传文档文件</template>
          </h2>
          <button type="button" class="text-sm text-[var(--color-text-muted)] hover:text-[var(--color-text-main)]" @click="closeDocModal">关闭</button>
        </div>
        <p v-if="docModalError" class="text-xs text-[var(--color-danger)]">{{ docModalError }}</p>
        <p v-if="docModalLoading" class="text-sm text-[var(--color-text-muted)]">加载中…</p>

        <template v-if="docModalMode === 'view'">
          <template v-if="docDetail">
            <p class="text-xs text-[var(--color-text-muted)]">
              标题：{{ docDetail.title || '无标题' }} · 版本 v{{ docDetail.version }} · {{ statusLabel(docDetail.status) }}
              <template v-if="docDetail.updatedAt"> · 更新于 {{ docDetail.updatedAt }}</template>
            </p>
            <p v-if="docDetail.errorMsg" class="text-xs text-[var(--color-danger)]">{{ docDetail.errorMsg }}</p>
            <pre class="whitespace-pre-wrap break-words text-sm leading-relaxed text-[var(--color-text-main)] bg-[var(--color-surface-bg)] border border-[var(--color-border)] rounded-lg p-3 max-h-[60vh] overflow-auto">{{ docDetail.content }}</pre>
          </template>
        </template>

        <template v-else-if="docModalMode === 'edit' || docModalMode === 'create'">
          <input
            v-model="docModalTitle"
            maxlength="255"
            class="w-full rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
            placeholder="标题（可空，自动用文件名/首行）"
            :disabled="docSaving"
          />
          <textarea
            v-model="docModalContent"
            rows="14"
            class="w-full rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
            placeholder="正文（纯文本；文件上传的文档显示已抽取文本，可在此修订）"
            :disabled="docSaving"
          />
          <div class="flex justify-end gap-2">
            <button type="button" class="rounded-lg border border-[var(--color-border-strong)] px-3 py-1.5 text-sm" :disabled="docSaving" @click="closeDocModal">取消</button>
            <button
              type="button"
              class="rounded-lg bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50"
              :disabled="docSaving"
              @click="saveDoc"
            >
              {{ docSaving ? '保存中…' : docModalMode === 'edit' ? '保存为新版本' : '新建并索引' }}
            </button>
          </div>
        </template>

        <template v-else-if="docModalMode === 'upload'">
          <input
            v-model="uploadTitle"
            maxlength="255"
            class="w-full rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
            placeholder="标题（可空，自动用文件名）"
            :disabled="uploadingDoc"
          />
          <p class="text-xs text-[var(--color-text-muted)]">
            支持 PDF、DOCX、XLSX、PPTX、HTML 及文本文件（txt/md/markdown/csv/json/log/yml/yaml/xml）；一次上传一个文件。
            <template v-if="limits">
              单个文件不超过 {{ formatBytesLimit(limits.maxFileBytes) || '不限' }}，正文不超过 {{ formatBytesLimit(limits.maxContentBytes) || '不限' }}。
            </template>
          </p>
          <div class="flex justify-end gap-2">
            <button type="button" class="rounded-lg border border-[var(--color-border-strong)] px-3 py-1.5 text-sm" :disabled="uploadingDoc" @click="closeDocModal">取消</button>
            <button
              type="button"
              class="rounded-lg bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50"
              :disabled="uploadingDoc"
              @click="pickFile"
            >
              {{ uploadingDoc ? '上传解析中…' : '选择文件并上传' }}
            </button>
          </div>
        </template>
      </div>
    </div>

    <!-- 重命名知识库弹窗 -->
    <div v-if="renameTarget" class="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4" @click.self="closeRename">
      <div class="w-full max-w-md rounded-xl bg-[var(--color-surface-card)] border border-[var(--color-border)] p-4 space-y-3">
        <h2 class="text-base font-semibold text-[var(--color-text-main)]">重命名知识库</h2>
        <p v-if="renameError" class="text-xs text-[var(--color-danger)]">{{ renameError }}</p>
        <input
          v-model="renameName"
          maxlength="128"
          class="w-full rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
          placeholder="新的库名"
          :disabled="renameBusy"
          @keyup.enter="submitRename"
        />
        <div class="flex justify-end gap-2">
          <button type="button" class="rounded-lg border border-[var(--color-border-strong)] px-3 py-1.5 text-sm" :disabled="renameBusy" @click="closeRename">取消</button>
          <button
            type="button"
            class="rounded-lg bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50"
            :disabled="renameBusy"
            @click="submitRename"
          >
            {{ renameBusy ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
