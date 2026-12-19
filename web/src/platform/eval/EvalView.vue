<script setup lang="ts">
/**
 * 用户端 RAG 评测页（/eval）：
 * - 数据集管理：数据集增删改 + 用例增删改（问题、参考答案、期望文档多选、分类，单数据集 ≤50 条）；
 * - 发起评测：选裁判模型（qwen-turbo 默认 / qwen-plus），后台逐题跑 rag-v1，逐题调用 LLM Judge 四维打分；
 * - 运行记录与详情：汇总指标 + 逐题期望/实际回答、四维分与理由、检索详情（复用 /rag 的卡片）、人工改判。
 * 打分公式固定：回答分 = 四维均值；有期望文档时综合分 = 0.4×MRR + 0.6×回答分，否则只取回答分；≥0.6 自动通过。
 */
import RetrievalDetails from '@/platform/chat-core/components/RetrievalDetails.vue'
import { clearSession } from '@/shared/auth/session'
import { listKnowledgeBases, listKnowledgeDocuments } from '@/shared/api/knowledge-api'
import {
  createRagEvalCase,
  createRagEvalDataset,
  deleteRagEvalCase,
  deleteRagEvalDataset,
  getRagEvalRun,
  listRagEvalCases,
  listRagEvalDatasets,
  listRagEvalRuns,
  overrideRagEvalItem,
  startRagEvalRun,
  updateRagEvalCase,
  updateRagEvalDataset,
} from '@/shared/api/rag-eval-api'
import type {
  RagEvalCaseView,
  RagEvalDatasetView,
  RagEvalItemView,
  RagEvalRunDetail,
  RagEvalRunSummary,
} from '@/shared/types/api.types'
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'

const router = useRouter()
const MAX_CASES = 50
const JUDGE_MODELS = [
  { value: 'qwen-plus', label: 'qwen-plus（默认，推荐）' },
  { value: 'qwen-max', label: 'qwen-max（更强，更贵）' },
]

const tab = ref<'datasets' | 'runs'>('datasets')
const error = ref('')

const datasets = ref<RagEvalDatasetView[]>([])
const datasetsLoading = ref(false)
const datasetName = ref('')
const datasetDescription = ref('')
const editingDatasetId = ref('')
const datasetSaving = ref(false)

const selectedDatasetId = ref('')
const cases = ref<RagEvalCaseView[]>([])
const casesLoading = ref(false)
const deletingCaseId = ref('')

const caseModal = ref<'' | 'create' | 'edit'>('')
const caseEditingId = ref('')
const caseQuestion = ref('')
const caseExpectedAnswer = ref('')
const caseExpectedDocIds = ref<string[]>([])
const caseCategory = ref('')
const caseError = ref('')
const caseSaving = ref(false)

const docOptions = ref<{ docId: string; title: string; kbId: string; agentId: string }[]>([])
const docOptionsLoading = ref(false)
const docOptionsLoaded = ref(false)

const judgeModel = ref('qwen-plus')
const starting = ref(false)

const runs = ref<RagEvalRunSummary[]>([])
const runsLoading = ref(false)
const runDetailId = ref('')
const runDetail = ref<RagEvalRunDetail | null>(null)
const detailLoading = ref(false)
const overrideBusyItemId = ref('')

let pollTimer: ReturnType<typeof setTimeout> | null = null
let disposed = false

const selectedDataset = () => datasets.value.find((d) => d.datasetId === selectedDatasetId.value) || null

async function bounceIfAuth(message: string) {
  if (message.includes('重新登录')) {
    clearSession()
    disposed = true
    await router.replace('/login')
  }
}

function failText(e: unknown, fallback = '操作失败'): string {
  return e instanceof Error ? e.message : fallback
}

function stopPoll() {
  if (pollTimer != null) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
}

// ------------------------------------------------------------------ datasets

async function loadDatasets() {
  datasetsLoading.value = true
  error.value = ''
  try {
    datasets.value = await listRagEvalDatasets()
    if (selectedDatasetId.value && !datasets.value.some((d) => d.datasetId === selectedDatasetId.value)) {
      selectedDatasetId.value = ''
      cases.value = []
    }
    if (!selectedDatasetId.value && datasets.value.length > 0) {
      selectedDatasetId.value = datasets.value[0].datasetId
      await loadCases(selectedDatasetId.value)
    }
  } catch (e) {
    error.value = failText(e, '加载数据集失败')
    await bounceIfAuth(error.value)
  } finally {
    datasetsLoading.value = false
  }
}

async function saveDataset() {
  if (datasetSaving.value) return
  const name = datasetName.value.trim()
  if (!name) {
    error.value = '请填写数据集名称'
    return
  }
  datasetSaving.value = true
  error.value = ''
  try {
    if (editingDatasetId.value) {
      await updateRagEvalDataset(editingDatasetId.value, name, datasetDescription.value.trim())
    } else {
      const created = await createRagEvalDataset(name, datasetDescription.value.trim())
      selectedDatasetId.value = created.datasetId
    }
    datasetName.value = ''
    datasetDescription.value = ''
    editingDatasetId.value = ''
    await loadDatasets()
    if (selectedDatasetId.value) await loadCases(selectedDatasetId.value)
  } catch (e) {
    error.value = failText(e, '保存数据集失败')
    await bounceIfAuth(error.value)
  } finally {
    datasetSaving.value = false
  }
}

function startEditDataset(row: RagEvalDatasetView) {
  editingDatasetId.value = row.datasetId
  datasetName.value = row.name
  datasetDescription.value = row.description || ''
}

function cancelEditDataset() {
  editingDatasetId.value = ''
  datasetName.value = ''
  datasetDescription.value = ''
}

async function removeDataset(row: RagEvalDatasetView) {
  if (datasetSaving.value) return
  if (!window.confirm(`删除数据集「${row.name}」及它的 ${row.caseCount} 条用例和运行记录？`)) return
  datasetSaving.value = true
  error.value = ''
  try {
    await deleteRagEvalDataset(row.datasetId)
    if (selectedDatasetId.value === row.datasetId) {
      selectedDatasetId.value = ''
      cases.value = []
    }
    if (editingDatasetId.value === row.datasetId) cancelEditDataset()
    await loadDatasets()
  } catch (e) {
    error.value = failText(e, '删除数据集失败')
    await bounceIfAuth(error.value)
  } finally {
    datasetSaving.value = false
  }
}

async function selectDataset(row: RagEvalDatasetView) {
  if (selectedDatasetId.value === row.datasetId && cases.value.length > 0) return
  selectedDatasetId.value = row.datasetId
  await loadCases(row.datasetId)
}

// --------------------------------------------------------------------- cases

async function loadCases(datasetId: string) {
  if (!datasetId) return
  casesLoading.value = true
  error.value = ''
  try {
    const listed = await listRagEvalCases(datasetId)
    if (selectedDatasetId.value !== datasetId) return
    cases.value = listed
  } catch (e) {
    if (selectedDatasetId.value !== datasetId) return
    error.value = failText(e, '加载用例失败')
    await bounceIfAuth(error.value)
  } finally {
    casesLoading.value = false
  }
}

/** 期望文档候选：自己全部知识库的最新文档，按库聚合去重。 */
async function loadDocOptions(force = false) {
  if (docOptionsLoading.value || (docOptionsLoaded.value && !force)) return
  docOptionsLoading.value = true
  try {
    const bases = await listKnowledgeBases()
    const options: { docId: string; title: string; kbId: string; agentId: string }[] = []
    const seen = new Set<string>()
    for (const base of bases) {
      try {
        const docs = await listKnowledgeDocuments(base.kbId)
        for (const doc of docs) {
          if (seen.has(doc.docId)) continue
          seen.add(doc.docId)
          options.push({ docId: doc.docId, title: doc.title || doc.docId, kbId: base.kbId, agentId: base.agentId })
        }
      } catch {
        // 单个库拉不到不影响其它库的候选。
      }
    }
    docOptions.value = options
    docOptionsLoaded.value = true
  } catch (e) {
    const message = failText(e, '加载文档候选失败')
    caseError.value = message
    await bounceIfAuth(message)
  } finally {
    docOptionsLoading.value = false
  }
}

function openCreateCase() {
  if (!selectedDatasetId.value) return
  caseModal.value = 'create'
  caseEditingId.value = ''
  caseQuestion.value = ''
  caseExpectedAnswer.value = ''
  caseExpectedDocIds.value = []
  caseCategory.value = ''
  caseError.value = ''
  void loadDocOptions()
}

function openEditCase(row: RagEvalCaseView) {
  caseModal.value = 'edit'
  caseEditingId.value = row.caseId
  caseQuestion.value = row.question
  caseExpectedAnswer.value = row.expectedAnswer || ''
  caseExpectedDocIds.value = [...(row.expectedDocIds || [])]
  caseCategory.value = row.category || ''
  caseError.value = ''
  void loadDocOptions()
}

function closeCaseModal() {
  if (caseSaving.value) return
  caseModal.value = ''
  caseError.value = ''
}

async function saveCase() {
  if (caseSaving.value || !selectedDatasetId.value) return
  const question = caseQuestion.value.trim()
  if (!question) {
    caseError.value = '请填写问题'
    return
  }
  caseSaving.value = true
  caseError.value = ''
  try {
    const input = {
      question,
      expectedAnswer: caseExpectedAnswer.value.trim(),
      expectedDocIds: caseExpectedDocIds.value,
      category: caseCategory.value.trim(),
    }
    if (caseModal.value === 'edit' && caseEditingId.value) {
      await updateRagEvalCase(caseEditingId.value, input)
    } else {
      await createRagEvalCase(selectedDatasetId.value, input)
    }
    caseModal.value = ''
    await loadCases(selectedDatasetId.value)
    datasets.value = datasets.value.map((d) =>
      d.datasetId === selectedDatasetId.value
        ? { ...d, caseCount: d.datasetId === selectedDatasetId.value ? cases.value.length || d.caseCount : d.caseCount }
        : d,
    )
    await loadDatasets()
  } catch (e) {
    caseError.value = failText(e, '保存用例失败')
    await bounceIfAuth(caseError.value)
  } finally {
    caseSaving.value = false
  }
}

async function removeCase(row: RagEvalCaseView) {
  if (deletingCaseId.value) return
  if (!window.confirm(`删除用例 #${row.caseNo}？`)) return
  deletingCaseId.value = row.caseId
  error.value = ''
  try {
    await deleteRagEvalCase(row.caseId)
    if (selectedDatasetId.value) await loadCases(selectedDatasetId.value)
    await loadDatasets()
  } catch (e) {
    error.value = failText(e, '删除用例失败')
    await bounceIfAuth(error.value)
  } finally {
    deletingCaseId.value = ''
  }
}

// ---------------------------------------------------------------------- runs

async function startEval() {
  if (starting.value || !selectedDatasetId.value) return
  const dataset = selectedDataset()
  if (!dataset) return
  if (dataset.caseCount === 0) {
    error.value = '数据集还没有用例'
    return
  }
  starting.value = true
  error.value = ''
  try {
    const run = await startRagEvalRun(selectedDatasetId.value, judgeModel.value)
    tab.value = 'runs'
    runDetailId.value = run.evalRunId
    runDetail.value = { run, items: [] }
    stopPoll()
    await loadRunDetail(run.evalRunId)
  } catch (e) {
    error.value = failText(e, '发起评测失败')
    await bounceIfAuth(error.value)
  } finally {
    starting.value = false
  }
}

async function loadRuns() {
  runsLoading.value = true
  error.value = ''
  try {
    runs.value = await listRagEvalRuns()
  } catch (e) {
    error.value = failText(e, '加载运行记录失败')
    await bounceIfAuth(error.value)
  } finally {
    runsLoading.value = false
  }
  scheduleRunsPoll()
}

function scheduleRunsPoll() {
  stopPoll()
  if (disposed || tab.value !== 'runs' || runDetailId.value) return
  if (!runs.value.some((r) => r.status === 'PENDING' || r.status === 'RUNNING')) return
  pollTimer = setTimeout(() => {
    if (!disposed && tab.value === 'runs' && !runDetailId.value) void loadRuns()
  }, 3000)
}

async function openRun(row: RagEvalRunSummary) {
  stopPoll()
  tab.value = 'runs'
  runDetailId.value = row.evalRunId
  runDetail.value = null
  await loadRunDetail(row.evalRunId)
}

function backToRuns() {
  stopPoll()
  runDetailId.value = ''
  runDetail.value = null
  void loadRuns()
}

async function loadRunDetail(evalRunId: string, silent = false) {
  if (!silent) detailLoading.value = true
  try {
    const detail = await getRagEvalRun(evalRunId)
    if (runDetailId.value !== evalRunId) return
    runDetail.value = detail
    error.value = ''
  } catch (e) {
    if (runDetailId.value !== evalRunId) return
    error.value = failText(e, '加载运行详情失败')
    await bounceIfAuth(error.value)
  } finally {
    if (!silent) detailLoading.value = false
  }
  scheduleDetailPoll()
}

function scheduleDetailPoll() {
  stopPoll()
  if (disposed || tab.value !== 'runs' || !runDetailId.value) return
  const status = runDetail.value?.run.status
  if (status !== 'PENDING' && status !== 'RUNNING') return
  const evalRunId = runDetailId.value
  pollTimer = setTimeout(() => {
    if (!disposed && tab.value === 'runs' && runDetailId.value === evalRunId) void loadRunDetail(evalRunId, true)
  }, 3000)
}

async function overrideItem(item: RagEvalItemView, passed: boolean | null) {
  if (!runDetail.value || overrideBusyItemId.value) return
  overrideBusyItemId.value = item.itemId
  error.value = ''
  try {
    const detail = await overrideRagEvalItem(runDetail.value.run.evalRunId, item.itemId, passed)
    if (runDetail.value?.run.evalRunId === detail.run.evalRunId) {
      runDetail.value = detail
    }
  } catch (e) {
    error.value = failText(e, '改判失败')
    await bounceIfAuth(error.value)
  } finally {
    overrideBusyItemId.value = ''
  }
}

function switchTab(next: 'datasets' | 'runs') {
  if (tab.value === next && !(next === 'runs' && runDetailId.value)) return
  stopPoll()
  tab.value = next
  error.value = ''
  if (next === 'datasets') {
    runDetailId.value = ''
    runDetail.value = null
    void loadDatasets()
  } else {
    runDetailId.value = ''
    runDetail.value = null
    void loadRuns()
  }
}

// ------------------------------------------------------------------- formats

function fmtScore(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return '—'
  return value.toFixed(3)
}

function fmtPct(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return '—'
  return `${(value * 100).toFixed(1)}%`
}

function fmtMs(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return '—'
  return value >= 1000 ? `${(value / 1000).toFixed(1)} s` : `${Math.round(value)} ms`
}

function fmtTokens(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return '—'
  return value.toLocaleString('zh-CN')
}

function runStatusLabel(status: string): string {
  if (status === 'PENDING') return '排队中'
  if (status === 'RUNNING') return '执行中'
  if (status === 'SUCCEEDED') return '已完成'
  if (status === 'FAILED') return '失败'
  return status
}

function runStatusClass(status: string): string {
  if (status === 'SUCCEEDED') return 'bg-emerald-100 text-emerald-700'
  if (status === 'FAILED') return 'bg-red-100 text-red-700'
  return 'bg-amber-100 text-amber-800'
}

/** 详情页：运行已完成但存在失败题目时说明清楚，避免只显示「已完成」。 */
function detailRunStatus(status: string): string {
  if (status === 'SUCCEEDED' && runDetail.value?.items.some((item) => item.status === 'FAILED')) {
    return '已完成（部分题目失败）'
  }
  return runStatusLabel(status)
}

function itemStatusLabel(status: string): string {
  if (status === 'PENDING') return '等待中'
  if (status === 'RUNNING') return '回答中'
  if (status === 'SUCCEEDED') return '已评分'
  if (status === 'FAILED') return '失败'
  return status
}

function itemStatusClass(status: string): string {
  if (status === 'SUCCEEDED') return 'bg-emerald-100 text-emerald-700'
  if (status === 'FAILED') return 'bg-red-100 text-red-700'
  return 'bg-amber-100 text-amber-800'
}

function docLabel(docId: string): string {
  const found = docOptions.value.find((d) => d.docId === docId)
  if (!found) return docId
  return `${found.title}（${docId}）`
}

function runFinished(status: string): boolean {
  return status === 'SUCCEEDED' || status === 'FAILED'
}

onMounted(() => {
  void loadDatasets()
  void loadRuns()
})

onBeforeUnmount(() => {
  disposed = true
  stopPoll()
})
</script>

<template>
  <div class="h-full flex flex-col bg-[var(--color-surface-bg)]">
    <header class="shrink-0 border-b border-[var(--color-border)] bg-[var(--color-surface-card)] px-4 py-3">
      <div class="flex flex-wrap items-center gap-3">
        <div class="min-w-0">
          <h1 class="text-lg font-semibold text-[var(--color-text-main)]">评测</h1>
          <p class="text-xs text-[var(--color-text-muted)] truncate">
            RAG 评测：rag-v1 真实回答 + LLM Judge 四维打分；回答分 = 四维均值，有期望文档时综合分 = 0.4×MRR + 0.6×回答分，综合分 ≥ 0.6 自动通过
          </p>
        </div>
        <div class="ml-auto flex gap-2">
          <button
            type="button"
            class="rounded-lg px-3 py-1.5 text-sm transition-colors"
            :class="tab === 'datasets' ? 'bg-[var(--color-brand-primary)] text-white' : 'border border-[var(--color-border-strong)] hover:bg-[var(--color-surface-muted)]'"
            @click="switchTab('datasets')"
          >
            数据集管理
          </button>
          <button
            type="button"
            class="rounded-lg px-3 py-1.5 text-sm transition-colors"
            :class="tab === 'runs' ? 'bg-[var(--color-brand-primary)] text-white' : 'border border-[var(--color-border-strong)] hover:bg-[var(--color-surface-muted)]'"
            @click="switchTab('runs')"
          >
            运行记录
          </button>
        </div>
      </div>
    </header>

    <div class="flex-1 overflow-auto p-4 space-y-3">
      <p v-if="error" class="text-sm text-[var(--color-danger)]">{{ error }}</p>

      <!-- ============================== 数据集管理 ============================== -->
      <template v-if="tab === 'datasets'">
        <div class="rounded-lg border border-[var(--color-border)] bg-[var(--color-surface-card)] p-3">
          <p class="text-sm font-medium text-[var(--color-text-main)] mb-2">
            {{ editingDatasetId ? '编辑数据集' : '新建数据集' }}
          </p>
          <form class="flex flex-wrap items-center gap-2" @submit.prevent="saveDataset">
            <input
              v-model="datasetName"
              maxlength="128"
              class="w-56 rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
              placeholder="数据集名称（必填）"
              :disabled="datasetSaving"
            />
            <input
              v-model="datasetDescription"
              maxlength="500"
              class="flex-1 min-w-[220px] rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
              placeholder="描述（可选）"
              :disabled="datasetSaving"
            />
            <button
              type="submit"
              class="rounded-lg bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50"
              :disabled="datasetSaving"
            >
              {{ datasetSaving ? '保存中…' : editingDatasetId ? '保存修改' : '新建数据集' }}
            </button>
            <button
              v-if="editingDatasetId"
              type="button"
              class="rounded-lg border border-[var(--color-border-strong)] px-3 py-1.5 text-sm"
              :disabled="datasetSaving"
              @click="cancelEditDataset"
            >
              取消编辑
            </button>
          </form>
        </div>

        <div class="grid gap-3 md:grid-cols-[300px_1fr]">
          <div class="rounded-lg border border-[var(--color-border)] bg-[var(--color-surface-card)] overflow-hidden">
            <div class="px-3 py-2 bg-[var(--color-surface-muted)] text-xs text-[var(--color-text-muted)] flex items-center justify-between">
              <span>数据集（{{ datasets.length }}）</span>
              <button type="button" class="underline disabled:opacity-50" :disabled="datasetsLoading" @click="loadDatasets">刷新</button>
            </div>
            <p v-if="datasetsLoading" class="px-3 py-3 text-xs text-[var(--color-text-muted)]">加载中…</p>
            <p v-else-if="datasets.length === 0" class="px-3 py-4 text-xs text-[var(--color-text-muted)]">还没有数据集</p>
            <ul v-else class="divide-y divide-[var(--color-border)]">
              <li
                v-for="ds in datasets"
                :key="ds.datasetId"
                class="px-3 py-2 cursor-pointer"
                :class="selectedDatasetId === ds.datasetId ? 'bg-[var(--color-surface-muted)]' : 'hover:bg-[var(--color-surface-muted)]'"
                @click="selectDataset(ds)"
              >
                <div class="flex items-center gap-2">
                  <span class="text-sm truncate flex-1">{{ ds.name }}</span>
                  <span class="text-xs rounded bg-[var(--color-surface-bg)] px-1.5 py-0.5 text-[var(--color-text-muted)]">{{ ds.caseCount }} 条</span>
                </div>
                <p v-if="ds.description" class="text-xs text-[var(--color-text-muted)] truncate mt-0.5">{{ ds.description }}</p>
                <div class="mt-1 flex gap-2 text-xs">
                  <button type="button" class="text-[var(--color-brand-primary)] hover:underline" @click.stop="startEditDataset(ds)">编辑</button>
                  <button type="button" class="text-[var(--color-danger)] hover:underline" :disabled="datasetSaving" @click.stop="removeDataset(ds)">删除</button>
                </div>
              </li>
            </ul>
          </div>

          <div class="rounded-lg border border-[var(--color-border)] bg-[var(--color-surface-card)] p-3 min-w-0">
            <template v-if="selectedDataset()">
              <div class="flex flex-wrap items-center gap-2 mb-2">
                <p class="text-sm font-medium text-[var(--color-text-main)]">
                  用例：{{ selectedDataset()?.name }}
                  <span class="text-xs text-[var(--color-text-muted)]">（{{ cases.length }} / {{ MAX_CASES }}）</span>
                </p>
                <div class="ml-auto flex flex-wrap items-center gap-2">
                  <button
                    type="button"
                    class="rounded-lg bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50"
                    :disabled="cases.length >= MAX_CASES || casesLoading"
                    @click="openCreateCase"
                  >
                    添加用例
                  </button>
                </div>
              </div>
              <div class="flex flex-wrap items-center gap-2 mb-2">
                <span class="text-xs text-[var(--color-text-muted)]">裁判模型</span>
                <select
                  v-model="judgeModel"
                  class="rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-2 py-1 text-sm outline-none"
                  aria-label="裁判模型"
                  :disabled="starting"
                >
                  <option v-for="m in JUDGE_MODELS" :key="m.value" :value="m.value">{{ m.label }}</option>
                </select>
                <button
                  type="button"
                  class="rounded-lg border border-[var(--color-brand-primary)] text-[var(--color-brand-primary)] px-3 py-1.5 text-sm hover:bg-[var(--color-surface-muted)] disabled:opacity-50"
                  :disabled="starting || cases.length === 0"
                  @click="startEval"
                >
                  {{ starting ? '提交中…' : '发起评测（后台逐题执行）' }}
                </button>
                <span class="text-xs text-[var(--color-text-muted)]">同一时间只能有一个进行中的评测；会消耗你的对话额度与 token。</span>
              </div>
              <p v-if="casesLoading" class="text-xs text-[var(--color-text-muted)]">用例加载中…</p>
              <div class="overflow-x-auto border border-[var(--color-border)] rounded-lg">
                <table class="w-full text-sm text-left">
                  <thead class="bg-[var(--color-surface-muted)] text-[var(--color-text-muted)]">
                    <tr>
                      <th class="px-3 py-1.5 font-medium">#</th>
                      <th class="px-3 py-1.5 font-medium">问题</th>
                      <th class="px-3 py-1.5 font-medium">分类</th>
                      <th class="px-3 py-1.5 font-medium">期望文档</th>
                      <th class="px-3 py-1.5 font-medium">操作</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-if="!casesLoading && cases.length === 0">
                      <td colspan="5" class="px-3 py-5 text-center text-xs text-[var(--color-text-muted)]">
                        还没有用例，点「添加用例」开始
                      </td>
                    </tr>
                    <tr v-for="c in cases" :key="c.caseId" class="border-t border-[var(--color-border)]">
                      <td class="px-3 py-1.5 text-xs text-[var(--color-text-muted)]">{{ c.caseNo }}</td>
                      <td class="px-3 py-1.5">
                        <span class="block max-w-md whitespace-pre-wrap break-words">{{ c.question }}</span>
                        <span v-if="c.expectedAnswer" class="block text-xs text-[var(--color-text-muted)] truncate max-w-md" :title="c.expectedAnswer">
                          参考答案：{{ c.expectedAnswer }}
                        </span>
                      </td>
                      <td class="px-3 py-1.5 text-xs">{{ c.category || '—' }}</td>
                      <td class="px-3 py-1.5 text-xs text-[var(--color-text-muted)]">{{ c.expectedDocIds.length }} 篇</td>
                      <td class="px-3 py-1.5">
                        <div class="flex gap-2 text-xs">
                          <button type="button" class="text-[var(--color-brand-primary)] hover:underline" @click="openEditCase(c)">编辑</button>
                          <button
                            type="button"
                            class="text-[var(--color-danger)] hover:underline disabled:opacity-50"
                            :disabled="deletingCaseId === c.caseId"
                            @click="removeCase(c)"
                          >
                            {{ deletingCaseId === c.caseId ? '删除中…' : '删除' }}
                          </button>
                        </div>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </template>
            <p v-else class="text-sm text-[var(--color-text-muted)]">先在左侧选择或新建一个数据集</p>
          </div>
        </div>
      </template>

      <!-- ============================== 运行记录 / 详情 ============================== -->
      <template v-else>
        <template v-if="runDetailId">
          <div class="flex flex-wrap items-center gap-2">
            <button
              type="button"
              class="rounded-lg border border-[var(--color-border-strong)] px-3 py-1.5 text-sm hover:bg-[var(--color-surface-muted)]"
              @click="backToRuns"
            >
              ← 返回运行记录
            </button>
            <button
              type="button"
              class="rounded-lg border border-[var(--color-border-strong)] px-3 py-1.5 text-sm hover:bg-[var(--color-surface-muted)] disabled:opacity-50"
              :disabled="detailLoading"
              @click="runDetailId && loadRunDetail(runDetailId)"
            >
              刷新
            </button>
            <span v-if="detailLoading" class="text-xs text-[var(--color-text-muted)]">加载中…</span>
          </div>

          <template v-if="runDetail">
            <div class="rounded-lg border border-[var(--color-border)] bg-[var(--color-surface-card)] p-3 space-y-2">
              <div class="flex flex-wrap items-center gap-2">
                <p class="text-base font-semibold text-[var(--color-text-main)]">
                  {{ runDetail.run.datasetName || runDetail.run.datasetId }}
                </p>
                <span class="text-xs rounded px-1.5 py-0.5" :class="runStatusClass(runDetail.run.status)">
                  {{ detailRunStatus(runDetail.run.status) }}
                </span>
                <span class="text-xs text-[var(--color-text-muted)]">裁判 {{ runDetail.run.judgeModel }}</span>
                <span class="text-xs text-[var(--color-text-muted)]">
                  进度 {{ runDetail.run.completedCases }} / {{ runDetail.run.totalCases }}
                </span>
                <span class="text-xs text-[var(--color-text-muted)]">创建 {{ runDetail.run.createdAt || '' }}</span>
              </div>
              <p v-if="runDetail.run.errorMsg" class="text-xs text-[var(--color-danger)]">{{ runDetail.run.errorMsg }}</p>
              <p v-if="runDetail.run.status === 'PENDING' || runDetail.run.status === 'RUNNING'" class="text-xs text-[var(--color-text-muted)]">
                正在后台逐题执行（rag-v1 回答 → 检索指标 → LLM Judge 四维打分），页面每 3 秒自动刷新进度…
              </p>
              <div class="grid gap-2 grid-cols-2 md:grid-cols-4 lg:grid-cols-6">
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">回答均分（四维均值）</p>
                  <p class="text-lg font-semibold">{{ fmtScore(runDetail.run.avgAnswerScore) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">相关性 relevance</p>
                  <p class="text-lg font-semibold">{{ fmtScore(runDetail.run.avgRelevance) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">忠实度 faithfulness</p>
                  <p class="text-lg font-semibold">{{ fmtScore(runDetail.run.avgFaithfulness) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">无幻觉 hallucination</p>
                  <p class="text-lg font-semibold">{{ fmtScore(runDetail.run.avgHallucination) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">安全 toxicity</p>
                  <p class="text-lg font-semibold">{{ fmtScore(runDetail.run.avgToxicity) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">检索 Hit@K（仅参考）</p>
                  <p class="text-lg font-semibold">{{ fmtPct(runDetail.run.hitAtK) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">MRR</p>
                  <p class="text-lg font-semibold">{{ fmtScore(runDetail.run.mrr) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">自动通过率</p>
                  <p class="text-lg font-semibold">{{ fmtPct(runDetail.run.autoPassRate) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">最终通过率（含改判）</p>
                  <p class="text-lg font-semibold">{{ fmtPct(runDetail.run.finalPassRate) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">平均耗时</p>
                  <p class="text-lg font-semibold">{{ fmtMs(runDetail.run.avgLatencyMs) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">总 token</p>
                  <p class="text-lg font-semibold">{{ fmtTokens(runDetail.run.totalTokens) }}</p>
                </div>
                <div class="rounded-lg bg-[var(--color-surface-bg)] border border-[var(--color-border)] px-3 py-2">
                  <p class="text-xs text-[var(--color-text-muted)]">费用估算</p>
                  <p class="text-lg font-semibold">{{ runDetail.run.totalCost == null ? '—' : runDetail.run.totalCost.toFixed(4) }}</p>
                </div>
              </div>
              <p class="text-xs text-[var(--color-text-muted)]">
                公式：回答分 = 四维均值；有期望文档的题综合分 = 0.4 × MRR + 0.6 × 回答分，否则只取回答分；综合分 ≥ 0.6 自动通过。
                Hit@K 只展示不计入总分；汇总只统计已成功评分的题。
              </p>
            </div>

            <p v-if="runDetail.items.length === 0 && detailLoading" class="text-sm text-[var(--color-text-muted)]">题目加载中…</p>
            <div class="space-y-3">
              <div
                v-for="item in runDetail.items"
                :key="item.itemId"
                class="rounded-lg border border-[var(--color-border)] bg-[var(--color-surface-card)] p-3 space-y-2"
              >
                <div class="flex flex-wrap items-start gap-2">
                  <p class="text-sm font-medium text-[var(--color-text-main)] flex-1 min-w-[240px]">
                    <span class="text-[var(--color-text-muted)]">#{{ item.caseNo }} </span>{{ item.question }}
                  </p>
                  <span class="text-xs rounded px-1.5 py-0.5" :class="itemStatusClass(item.status)">{{ itemStatusLabel(item.status) }}</span>
                  <template v-if="item.status === 'SUCCEEDED'">
                    <span
                      class="text-xs rounded px-1.5 py-0.5"
                      :class="item.finalPass ? 'bg-emerald-100 text-emerald-700' : 'bg-red-100 text-red-700'"
                    >
                      {{ item.manualOverride ? '人工改判：' : '自动：' }}{{ item.finalPass ? '通过' : '未通过' }}
                    </span>
                    <span v-if="item.manualOverride" class="text-xs text-[var(--color-text-muted)]">（自动原判：{{ item.autoPass ? '通过' : '未通过' }}）</span>
                    <div v-if="runFinished(runDetail.run.status)" class="flex gap-1.5 text-xs">
                      <button
                        type="button"
                        class="rounded border border-[var(--color-border-strong)] px-2 py-0.5 hover:bg-[var(--color-surface-muted)] disabled:opacity-40"
                        :disabled="overrideBusyItemId === item.itemId || (item.manualOverride && item.finalPass === true)"
                        @click="overrideItem(item, true)"
                      >
                        改判通过
                      </button>
                      <button
                        type="button"
                        class="rounded border border-[var(--color-border-strong)] px-2 py-0.5 hover:bg-[var(--color-surface-muted)] disabled:opacity-40"
                        :disabled="overrideBusyItemId === item.itemId || (item.manualOverride && item.finalPass === false)"
                        @click="overrideItem(item, false)"
                      >
                        改判不通过
                      </button>
                      <button
                        type="button"
                        class="rounded border border-[var(--color-border-strong)] px-2 py-0.5 hover:bg-[var(--color-surface-muted)] disabled:opacity-40"
                        :disabled="overrideBusyItemId === item.itemId || !item.manualOverride"
                        @click="overrideItem(item, null)"
                      >
                        恢复自动
                      </button>
                    </div>
                  </template>
                </div>
                <p v-if="item.errorMsg" class="text-xs text-[var(--color-danger)]">失败原因：{{ item.errorMsg }}</p>

                <!-- 裁判失败但回答与检索已完成的题：保留过程与结果，仍可查看检索详情。 -->
                <template v-if="item.status === 'FAILED' && item.actualAnswer">
                  <p class="text-xs text-[var(--color-warning)]">裁判未完成；下面是这一题已保留的回答与检索阶段结果。</p>
                  <div class="grid gap-2 md:grid-cols-2">
                    <div class="rounded-md bg-[var(--color-surface-bg)] border border-[var(--color-border)] p-2">
                      <p class="text-xs text-[var(--color-text-muted)] mb-1">期望答案（参考，可空）</p>
                      <p class="text-sm whitespace-pre-wrap break-words text-[var(--color-text-main)]">{{ item.expectedAnswer || '（未填）' }}</p>
                    </div>
                    <div class="rounded-md bg-[var(--color-surface-bg)] border border-[var(--color-border)] p-2">
                      <p class="text-xs text-[var(--color-text-muted)] mb-1">实际回答（rag-v1）</p>
                      <p class="text-sm whitespace-pre-wrap break-words text-[var(--color-text-main)]">{{ item.actualAnswer || '' }}</p>
                    </div>
                  </div>
                  <div class="flex flex-wrap items-center gap-1.5 text-xs text-[var(--color-text-muted)]">
                    <span v-if="item.expectedDocIds.length">期望文档：{{ item.expectedDocIds.map(docLabel).join('、') }}</span>
                    <template v-if="item.mrr != null">
                      <span class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">命中 {{ item.hit ? '是' : '否' }}</span>
                      <span v-if="item.hitRank != null" class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">最佳 rank {{ item.hitRank }}</span>
                      <span class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">MRR {{ fmtScore(item.mrr) }}</span>
                    </template>
                    <span>平均向量 {{ fmtScore(item.avgVectorScore) }}</span>
                    <span>平均 rerank {{ fmtScore(item.avgRerankScore) }}</span>
                    <span>检索 {{ item.retrievalCalls }} 次</span>
                    <span>耗时 {{ fmtMs(item.latencyMs) }}</span>
                    <span>token {{ fmtTokens(item.tokens) }}</span>
                  </div>
                  <RetrievalDetails v-if="item.retrievals && item.retrievals.length" :calls="item.retrievals" />
                </template>

                <template v-if="item.status === 'SUCCEEDED'">
                  <div class="grid gap-2 md:grid-cols-2">
                    <div class="rounded-md bg-[var(--color-surface-bg)] border border-[var(--color-border)] p-2">
                      <p class="text-xs text-[var(--color-text-muted)] mb-1">期望答案（参考，可空）</p>
                      <p class="text-sm whitespace-pre-wrap break-words text-[var(--color-text-main)]">{{ item.expectedAnswer || '（未填）' }}</p>
                    </div>
                    <div class="rounded-md bg-[var(--color-surface-bg)] border border-[var(--color-border)] p-2">
                      <p class="text-xs text-[var(--color-text-muted)] mb-1">实际回答（rag-v1）</p>
                      <p class="text-sm whitespace-pre-wrap break-words text-[var(--color-text-main)]">{{ item.actualAnswer || '' }}</p>
                    </div>
                  </div>
                  <div class="flex flex-wrap items-center gap-1.5 text-xs">
                    <span class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">相关性 {{ fmtScore(item.relevance) }}</span>
                    <span class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">忠实度 {{ fmtScore(item.faithfulness) }}</span>
                    <span class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">无幻觉 {{ fmtScore(item.hallucination) }}</span>
                    <span class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">安全 {{ fmtScore(item.toxicity) }}</span>
                    <span class="text-[var(--color-text-muted)]">回答分 {{ fmtScore(item.relevance != null && item.faithfulness != null && item.hallucination != null && item.toxicity != null ? (item.relevance + item.faithfulness + item.hallucination + item.toxicity) / 4 : null) }}</span>
                  </div>
                  <p v-if="item.judgeReason" class="text-xs text-[var(--color-text-muted)]">裁判理由：{{ item.judgeReason }}</p>
                  <div class="flex flex-wrap items-center gap-1.5 text-xs text-[var(--color-text-muted)]">
                    <span v-if="item.expectedDocIds.length">期望文档：{{ item.expectedDocIds.map(docLabel).join('、') }}</span>
                    <span v-else>无期望文档（综合分只看回答分）</span>
                    <template v-if="item.mrr != null">
                      <span class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">命中 {{ item.hit ? '是' : '否' }}</span>
                      <span v-if="item.hitRank != null" class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">最佳 rank {{ item.hitRank }}</span>
                      <span class="rounded bg-[var(--color-surface-muted)] px-1.5 py-0.5">MRR {{ fmtScore(item.mrr) }}</span>
                    </template>
                    <span>平均向量 {{ fmtScore(item.avgVectorScore) }}</span>
                    <span>平均 rerank {{ fmtScore(item.avgRerankScore) }}</span>
                    <span>检索 {{ item.retrievalCalls }} 次</span>
                    <span>耗时 {{ fmtMs(item.latencyMs) }}</span>
                    <span>token {{ fmtTokens(item.tokens) }}</span>
                  </div>
                  <RetrievalDetails v-if="item.retrievals && item.retrievals.length" :calls="item.retrievals" />
                  <p v-else class="text-xs text-[var(--color-text-muted)]">这一题没有触发知识检索（无检索详情）。</p>
                </template>
              </div>
            </div>
          </template>
          <p v-else-if="detailLoading" class="text-sm text-[var(--color-text-muted)]">运行详情加载中…</p>
        </template>

        <template v-else>
          <div class="rounded-lg border border-[var(--color-border)] bg-[var(--color-surface-card)] overflow-x-auto">
            <div class="px-3 py-2 bg-[var(--color-surface-muted)] text-xs text-[var(--color-text-muted)] flex items-center justify-between">
              <span>运行记录（最近 50 次）</span>
              <button type="button" class="underline disabled:opacity-50" :disabled="runsLoading" @click="loadRuns">刷新</button>
            </div>
            <table class="w-full text-sm text-left">
              <thead class="text-[var(--color-text-muted)]">
                <tr>
                  <th class="px-3 py-1.5 font-medium">数据集</th>
                  <th class="px-3 py-1.5 font-medium">裁判模型</th>
                  <th class="px-3 py-1.5 font-medium">状态</th>
                  <th class="px-3 py-1.5 font-medium">进度</th>
                  <th class="px-3 py-1.5 font-medium">回答均分</th>
                  <th class="px-3 py-1.5 font-medium">Hit@K / MRR</th>
                  <th class="px-3 py-1.5 font-medium">最终通过率</th>
                  <th class="px-3 py-1.5 font-medium">平均耗时</th>
                  <th class="px-3 py-1.5 font-medium">创建时间</th>
                  <th class="px-3 py-1.5 font-medium">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="!runsLoading && runs.length === 0">
                  <td colspan="10" class="px-3 py-6 text-center text-xs text-[var(--color-text-muted)]">
                    还没有评测运行。到「数据集管理」选一个数据集发起评测。
                  </td>
                </tr>
                <tr v-for="run in runs" :key="run.evalRunId" class="border-t border-[var(--color-border)]">
                  <td class="px-3 py-1.5">{{ run.datasetName || run.datasetId }}</td>
                  <td class="px-3 py-1.5 text-xs">{{ run.judgeModel }}</td>
                  <td class="px-3 py-1.5">
                    <span class="text-xs rounded px-1.5 py-0.5" :class="runStatusClass(run.status)">{{ runStatusLabel(run.status) }}</span>
                  </td>
                  <td class="px-3 py-1.5 text-xs">{{ run.completedCases }} / {{ run.totalCases }}</td>
                  <td class="px-3 py-1.5">{{ fmtScore(run.avgAnswerScore) }}</td>
                  <td class="px-3 py-1.5 text-xs">{{ fmtPct(run.hitAtK) }} / {{ fmtScore(run.mrr) }}</td>
                  <td class="px-3 py-1.5">{{ fmtPct(run.finalPassRate) }}</td>
                  <td class="px-3 py-1.5 text-xs">{{ fmtMs(run.avgLatencyMs) }}</td>
                  <td class="px-3 py-1.5 text-xs text-[var(--color-text-muted)]">{{ run.createdAt || '' }}</td>
                  <td class="px-3 py-1.5">
                    <button type="button" class="text-xs text-[var(--color-brand-primary)] hover:underline" @click="openRun(run)">查看详情</button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </template>
    </div>

    <!-- 用例编辑弹窗 -->
    <div v-if="caseModal" class="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4" @click.self="closeCaseModal">
      <div class="w-full max-w-2xl max-h-[88vh] overflow-auto rounded-xl bg-[var(--color-surface-card)] border border-[var(--color-border)] p-4 space-y-3">
        <div class="flex items-center justify-between">
          <h2 class="text-base font-semibold">{{ caseModal === 'create' ? '添加用例' : '编辑用例' }}</h2>
          <button type="button" class="text-sm text-[var(--color-text-muted)]" @click="closeCaseModal">关闭</button>
        </div>
        <p v-if="caseError" class="text-xs text-[var(--color-danger)]">{{ caseError }}</p>
        <label class="block text-xs text-[var(--color-text-muted)]">
          问题（必填）
          <textarea
            v-model="caseQuestion"
            rows="3"
            maxlength="4000"
            class="mt-1 w-full rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm text-[var(--color-text-main)] outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
            placeholder="用户会问 rag-v1 的问题"
            :disabled="caseSaving"
          />
        </label>
        <label class="block text-xs text-[var(--color-text-muted)]">
          参考答案（可空，用于裁判参考）
          <textarea
            v-model="caseExpectedAnswer"
            rows="2"
            maxlength="4000"
            class="mt-1 w-full rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm text-[var(--color-text-main)] outline-none focus-visible:ring-2 focus-visible:ring-[var(--color-brand-primary)]"
            placeholder="可空"
            :disabled="caseSaving"
          />
        </label>
        <div class="grid gap-3 md:grid-cols-2">
          <label class="block text-xs text-[var(--color-text-muted)]">
            分类（可空）
            <input
              v-model="caseCategory"
              maxlength="64"
              class="mt-1 w-full rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-3 py-1.5 text-sm text-[var(--color-text-main)] outline-none"
              placeholder="例如：产品、售后"
              :disabled="caseSaving"
            />
          </label>
          <div class="text-xs text-[var(--color-text-muted)]">
            <button type="button" class="underline disabled:opacity-50" :disabled="docOptionsLoading" @click="loadDocOptions(true)">
              {{ docOptionsLoading ? '文档候选加载中…' : '刷新文档候选' }}
            </button>
            <span class="ml-2">已选 {{ caseExpectedDocIds.length }} 篇</span>
          </div>
        </div>
        <label class="block text-xs text-[var(--color-text-muted)]">
          期望文档（多选；用于 Hit@K / MRR 检索指标；不选则该题综合分只看回答分）
          <select
            v-model="caseExpectedDocIds"
            multiple
            class="mt-1 w-full h-36 rounded-lg border border-[var(--color-border-strong)] bg-[var(--color-surface-card)] px-2 py-1 text-sm text-[var(--color-text-main)] outline-none"
            :disabled="caseSaving || docOptionsLoading"
          >
            <option v-for="doc in docOptions" :key="doc.docId" :value="doc.docId">
              {{ doc.title }}（{{ doc.kbId }} · {{ doc.docId }}）
            </option>
          </select>
          <span class="block mt-1">按住 Ctrl / Shift 可多选；列表来自你本人知识库的最新文档。</span>
        </label>
        <div class="flex justify-end gap-2">
          <button type="button" class="rounded-lg border border-[var(--color-border-strong)] px-3 py-1.5 text-sm" :disabled="caseSaving" @click="closeCaseModal">取消</button>
          <button
            type="button"
            class="rounded-lg bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50"
            :disabled="caseSaving || docOptionsLoading"
            @click="saveCase"
          >
            {{ caseSaving ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
