<script setup lang="ts">
/**
 * 知识库问答视图。只放会话列表 + ChatContainer；不做待确认、通知、附件。
 * 会话列表只取 agentId=rag-v1 的历史（服务端按 agent 隔离）；后端 WEB 通道认显式 agentId。
 */
import ChatContainer from '@/platform/chat-core/components/ChatContainer.vue'
import { useChatStore } from '@/platform/chat-core/stores/useChatStore'
import { listMessages, listSessions } from '@/shared/api/session-api'
import { getSessionRetrievals } from '@/shared/api/knowledge-api'
import { clearSession, loadSession } from '@/shared/auth/session'
import type { KnowledgeRetrievalDetail, SessionSummary } from '@/shared/types/api.types'
import { computed, onBeforeUnmount, onMounted, ref, unref, type Ref } from 'vue'
import { useRouter } from 'vue-router'

const AGENT_ID = 'rag-v1'

const router = useRouter()
const chatStore = useChatStore()
const session = loadSession()
const sessionId = ref<string>(crypto.randomUUID())
/** 当前是否正在看「库里拉下来的会话」（用于空态文案） */
const historyOpened = ref(false)
const loadingHistory = ref(false)
const loadingSessions = ref(false)
const sessionRows = ref<SessionSummary[]>([])
const chatRef = ref<InstanceType<typeof ChatContainer> | null>(null)

const identity = computed(() => session?.displayName || '已登录')
/** 当前 id 还不在历史列表里：空白新对话草稿。 */
const isDraftSession = computed(
  () => !sessionRows.value.some((row) => row.sessionId === sessionId.value),
)
const emptyHint = computed(() => {
  if (historyOpened.value) {
    return '该会话还没有已保存的消息（只有成功结束的对话会写入历史）。'
  }
  if (isDraftSession.value) {
    return '这是新对话。发送第一条消息后，左侧会出现历史记录。'
  }
  return '发送一条消息开始对话，或从左侧打开历史会话。'
})
const emptySubHint =
  '回答只依据你上传到知识库的文档；可先到「知识库」页建库，并把归属选为「知识库问答」。'

/** 子组件 expose 的 streaming 是 Ref，要用 unref 才能跟上流式状态。 */
const busy = computed(() => {
  const flag = chatRef.value?.streaming as Ref<boolean> | boolean | undefined
  return loadingHistory.value || !!unref(flag)
})

/** 顶栏短提示。重复点击会重置计时。 */
const newChatFlash = ref('')
let newChatFlashTimer: ReturnType<typeof setTimeout> | null = null

/** 拉 rag-v1 的会话列表；失败写进聊天内核错误区。 */
async function refreshSessions() {
  loadingSessions.value = true
  try {
    sessionRows.value = await listSessions(AGENT_ID)
  } catch (e) {
    const message = e instanceof Error ? e.message : '会话列表加载失败'
    chatRef.value?.setError(message)
    if (message.includes('重新登录')) {
      clearSession()
      await router.replace('/login')
    }
  } finally {
    loadingSessions.value = false
  }
}

/** 把服务端气泡灌进本地 store。role 只认 user/assistant，其它丢掉。 */
async function loadHistory(targetSessionId: string) {
  loadingHistory.value = true
  chatRef.value?.clearError()
  try {
    const rows = await listMessages(targetSessionId)
    let retrievals: KnowledgeRetrievalDetail[] = []
    try {
      retrievals = await getSessionRetrievals(targetSessionId)
    } catch {
      // 检索详情是增强信息，拉不到不挡历史消息。
      retrievals = []
    }
    const byRun = new Map<string, KnowledgeRetrievalDetail[]>()
    for (const call of retrievals) {
      if (!call.runId) {
        continue
      }
      const group = byRun.get(call.runId) || []
      group.push(call)
      byRun.set(call.runId, group)
    }
    chatStore.replaceMessages(
      AGENT_ID,
      targetSessionId,
      rows
        .filter((row) => row.role === 'user' || row.role === 'assistant')
        .map((row) => ({
          id: `hist-${row.seq}`,
          role: row.role as 'user' | 'assistant',
          content: row.content ?? '',
          retrievals: row.role === 'assistant' && row.runId ? byRun.get(row.runId) : undefined,
        })),
    )
  } catch (e) {
    const message = e instanceof Error ? e.message : '消息历史加载失败'
    chatRef.value?.setError(message)
    if (message.includes('重新登录')) {
      clearSession()
      await router.replace('/login')
    }
  } finally {
    loadingHistory.value = false
  }
}

/** 侧栏点开已有会话：停流、切 id、拉历史。 */
async function openSession(row: SessionSummary) {
  if (row.sessionId === sessionId.value || busy.value) {
    return
  }
  chatRef.value?.abortIfStreaming()
  sessionId.value = row.sessionId
  historyOpened.value = true
  await loadHistory(row.sessionId)
}

/** 换新 sessionId，不拉历史。已在空白草稿上再点时只给反馈。 */
function newChat() {
  chatRef.value?.abortIfStreaming()
  chatRef.value?.clearError()
  const alreadyDraft =
    isDraftSession.value && chatStore.getMessages(AGENT_ID, sessionId.value).length === 0
  if (alreadyDraft) {
    flashNewChat('已是空白新对话，直接输入即可')
    return
  }
  const previousId = sessionId.value
  sessionId.value = crypto.randomUUID()
  historyOpened.value = false
  // 清掉刚离开的会话本地气泡，避免占内存；新 id 本来就是空的。
  if (previousId) {
    chatStore.clearMessages(AGENT_ID, previousId)
  }
  flashNewChat('已开始新对话')
}

function flashNewChat(message: string) {
  newChatFlash.value = message
  if (newChatFlashTimer) {
    clearTimeout(newChatFlashTimer)
  }
  newChatFlashTimer = setTimeout(() => {
    newChatFlash.value = ''
    newChatFlashTimer = null
  }, 2200)
}

/** 列表标题：空标题用短 id。 */
function rowLabel(row: SessionSummary): string {
  const title = (row.title || '').trim()
  if (title) {
    return title
  }
  return `${row.sessionId.slice(0, 8)}…`
}

/** 最近活动时间转成相对说法；解析不了就原样显示。 */
function formatRelativeActiveAt(raw: string | null | undefined): string {
  const text = (raw ?? '').trim()
  if (!text) {
    return ''
  }
  const time = Date.parse(text)
  if (!Number.isFinite(time)) {
    return text
  }
  const delta = Date.now() - time
  if (delta < 0) {
    return text
  }
  const minute = 60_000
  const hour = 60 * minute
  const day = 24 * hour
  if (delta < minute) {
    return '刚刚'
  }
  if (delta < hour) {
    return `${Math.floor(delta / minute)} 分钟前`
  }
  if (delta < day) {
    return `${Math.floor(delta / hour)} 小时前`
  }
  if (delta < 7 * day) {
    return `${Math.floor(delta / day)} 天前`
  }
  const date = new Date(time)
  const month = String(date.getMonth() + 1).padStart(2, '0')
  const dayOfMonth = String(date.getDate()).padStart(2, '0')
  return `${month}-${dayOfMonth}`
}

/** 一轮对话结束后刷新会话列表（新对话会在这里出现在列表里）。 */
async function onSent() {
  await refreshSessions()
}

onMounted(() => {
  void refreshSessions()
})

onBeforeUnmount(() => {
  if (newChatFlashTimer) {
    clearTimeout(newChatFlashTimer)
    newChatFlashTimer = null
  }
})
</script>

<template>
  <ChatContainer
    ref="chatRef"
    class="h-full"
    :agent-id="AGENT_ID"
    :session-id="sessionId"
    title="知识库问答"
    :identity="identity"
    :loading-history="loadingHistory"
    :empty-hint="emptyHint"
    :empty-sub-hint="emptySubHint"
    @sent="onSent"
    @need-login="() => {}"
  >
    <template #sidebar>
      <aside class="w-64 h-full border-r border-[var(--color-border)] bg-[var(--color-surface-card)] flex flex-col">
        <div class="p-3 border-b border-[var(--color-border)] space-y-2">
          <p class="text-sm font-semibold text-[var(--color-brand-primary)]">会话</p>
          <button
            type="button"
            class="w-full rounded-lg px-3 py-2 text-sm disabled:opacity-50 transition-colors"
            :class="isDraftSession
              ? 'border-2 border-[var(--color-brand-primary)] bg-[color-mix(in_srgb,var(--color-brand-primary)_14%,var(--color-surface-card))] text-[var(--color-brand-primary)] font-medium'
              : 'bg-[var(--color-brand-primary)] text-white'"
            :disabled="busy"
            @click="newChat"
          >
            {{ isDraftSession ? '新对话（当前）' : '新对话' }}
          </button>
          <p
            v-if="newChatFlash"
            class="text-xs text-[var(--color-brand-primary)] leading-snug"
            role="status"
          >
            {{ newChatFlash }}
          </p>
        </div>
        <div class="flex-1 min-h-0 overflow-y-auto p-2 space-y-1.5">
          <div
            v-if="isDraftSession"
            class="w-full text-left rounded-lg px-2.5 py-2.5 text-sm font-medium text-[var(--color-brand-primary)] ring-1 ring-[var(--color-brand-primary)]"
            :style="{ backgroundColor: 'color-mix(in srgb, var(--color-brand-primary) 12%, var(--color-surface-card))' }"
          >
            <span class="block truncate">新对话（未发送）</span>
            <span class="block truncate text-xs text-[var(--color-text-muted)] font-normal">
              草稿
            </span>
          </div>
          <p v-if="loadingSessions" class="px-2 py-2 text-xs text-[var(--color-text-muted)]">加载中…</p>
          <p
            v-else-if="sessionRows.length === 0 && !isDraftSession"
            class="px-2 py-2 text-xs text-[var(--color-text-muted)]"
          >
            还没有历史会话
          </p>
          <button
            v-for="row in sessionRows"
            :key="row.sessionId"
            type="button"
            class="w-full text-left rounded-lg px-2.5 py-2.5 text-sm hover:bg-[var(--color-surface-muted)] disabled:opacity-50"
            :class="row.sessionId === sessionId
              ? 'text-[var(--color-brand-primary)] font-medium'
              : 'text-[var(--color-text-main)]'"
            :style="row.sessionId === sessionId
              ? { backgroundColor: 'color-mix(in srgb, var(--color-brand-primary) 12%, var(--color-surface-card))' }
              : undefined"
            :disabled="busy"
            @click="openSession(row)"
          >
            <span class="block truncate font-medium">{{ rowLabel(row) }}</span>
            <span
              class="block truncate text-xs text-[var(--color-text-muted)]"
              :title="row.lastActiveAt || undefined"
            >
              {{ formatRelativeActiveAt(row.lastActiveAt) }}
            </span>
          </button>
        </div>

        <div class="border-t border-[var(--color-border)] p-3 space-y-1">
          <RouterLink
            to="/kb"
            class="block text-sm font-medium text-[var(--color-brand-primary)] hover:underline"
          >
            知识库管理 →
          </RouterLink>
          <p class="text-xs text-[var(--color-text-muted)] leading-snug">
            回答只依据绑定到「知识库问答」的知识库；建库时把归属选成本 Agent。
          </p>
        </div>
      </aside>
    </template>
  </ChatContainer>
</template>
