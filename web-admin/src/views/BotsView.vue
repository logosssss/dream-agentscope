<script setup lang="ts">
/**
 * Bot 接入管理：Bot 配置、外部用户绑定、群白名单。
 * 只配置 secretRef（环境变量/属性名），本页不保存也不显示平台密钥值。
 */
import {
  deleteBotBinding,
  getBotPushDelivery,
  listBotBindings,
  listBotGroups,
  listBotPushLogs,
  listBotPushSchedules,
  listBots,
  pushBotMessage,
  retryBotPushLog,
  saveBotPushSchedule,
  saveBot,
  saveBotGroup,
  setBotEnabled,
  setBotGroupEnabled,
  setBotPushScheduleEnabled,
  type BotBinding,
  type BotConfig,
  type BotGroup,
  type BotPushLog,
  type BotPushSchedule,
} from '@/shared/api/bot-api'
import { computed, onMounted, reactive, ref } from 'vue'

const bots = ref<BotConfig[]>([])
// 微信 ClawBot（weixin-ilink）只能在用户最近一条消息的上下文内回复，不参与主动/定时推送。
const pushableBots = computed(() => bots.value.filter((bot) => bot.channel !== 'weixin-ilink'))
const bindings = ref<BotBinding[]>([])
const groups = ref<BotGroup[]>([])
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const message = ref('')
const bindingFilter = reactive({ tenantId: '', botId: '' })
const groupFilter = ref('')

const botForm = reactive({
  botId: '',
  tenantId: '',
  channel: 'wecom',
  name: '',
  secretRef: '',
  enabled: true,
})

const groupForm = reactive({
  botId: '',
  externalGroupId: '',
  name: '',
  defaultActorExternalUserId: '',
  enabled: true,
})

const pushForm = reactive<{
  botId: string
  targetType: 'single' | 'group'
  targetId: string
  text: string
}>({
  botId: '',
  targetType: 'single',
  targetId: '',
  text: '',
})
const pushSending = ref(false)
const singleTargets = computed(() => bindings.value.filter((item) => item.botId === pushForm.botId))
const groupTargets = computed(() => groups.value.filter((item) => item.botId === pushForm.botId && item.enabled))

const pushSchedules = ref<BotPushSchedule[]>([])
const pushLogs = ref<BotPushLog[]>([])
const deliveryByKey = reactive<Record<string, string>>({})
const scheduleSaving = ref(false)
const scheduleError = ref('')
const scheduleForm = reactive<{
  scheduleId: string
  botId: string
  targetType: 'single' | 'group'
  targetId: string
  text: string
  mode: 'FIXED' | 'AGENT'
  prompt: string
  actorExternalUserId: string
  cronExpr: string
  timezone: string
  enabled: boolean
}>({
  scheduleId: '',
  botId: '',
  targetType: 'single',
  targetId: '',
  text: '',
  mode: 'FIXED',
  prompt: '',
  actorExternalUserId: '',
  cronExpr: '0 8 * * *',
  timezone: 'Asia/Shanghai',
  enabled: true,
})
const scheduleSingleTargets = computed(() => bindings.value.filter((item) => item.botId === scheduleForm.botId))
const scheduleGroupTargets = computed(() => groups.value.filter((item) => item.botId === scheduleForm.botId && item.enabled))
const groupBindingTargets = computed(() => bindings.value.filter((item) => item.botId === groupForm.botId))
const selectedScheduleGroup = computed(() => groups.value.find((item) => item.botId === scheduleForm.botId
  && item.externalGroupId === scheduleForm.targetId))

function onPushBotOrTypeChange() {
  pushForm.targetId = ''
}

function onScheduleBotOrTypeChange() {
  scheduleForm.targetId = ''
  scheduleForm.actorExternalUserId = ''
  maybeAutoActor()
}

function onScheduleModeChange() {
  scheduleForm.actorExternalUserId = ''
  maybeAutoActor()
}

function maybeAutoActor() {
  if (scheduleForm.mode !== 'AGENT' || scheduleForm.targetType !== 'group'
    || scheduleForm.actorExternalUserId) {
    return
  }
  const selectedGroup = groups.value.find((item) => item.botId === scheduleForm.botId
    && item.externalGroupId === scheduleForm.targetId)
  if (selectedGroup?.defaultActorExternalUserId) {
    scheduleForm.actorExternalUserId = selectedGroup.defaultActorExternalUserId
  } else if (scheduleSingleTargets.value.length === 1) {
    scheduleForm.actorExternalUserId = scheduleSingleTargets.value[0].externalUserId
  }
}

function newSchedule() {
  scheduleError.value = ''
  scheduleForm.scheduleId = ''
  scheduleForm.targetId = ''
  scheduleForm.text = ''
  scheduleForm.mode = 'FIXED'
  scheduleForm.prompt = ''
  scheduleForm.actorExternalUserId = ''
  scheduleForm.cronExpr = '0 8 * * *'
  scheduleForm.timezone = 'Asia/Shanghai'
  scheduleForm.enabled = true
}

function editSchedule(row: BotPushSchedule) {
  scheduleError.value = ''
  scheduleForm.scheduleId = row.scheduleId
  scheduleForm.botId = row.botId
  scheduleForm.targetType = row.targetType
  scheduleForm.targetId = row.targetId
  scheduleForm.text = row.text
  scheduleForm.mode = row.mode || 'FIXED'
  scheduleForm.prompt = row.prompt || ''
  scheduleForm.actorExternalUserId = row.actorExternalUserId || ''
  scheduleForm.cronExpr = row.cronExpr
  scheduleForm.timezone = row.timezone || 'Asia/Shanghai'
  scheduleForm.enabled = row.enabled
  message.value = `正在编辑定时推送：${row.scheduleId}`
}

async function refreshSchedules() {
  try {
    pushSchedules.value = await listBotPushSchedules()
  } catch {
    // 管理进程/迁移尚未就绪时不阻塞页面其他区域
    pushSchedules.value = []
  }
}

async function refreshLogs() {
  try {
    pushLogs.value = await listBotPushLogs()
  } catch {
    pushLogs.value = []
  }
}

function sourceLabel(source: string): string {
  if (source === 'SCHEDULE') return '定时'
  if (source === 'RETRY') return '重试'
  return '手动'
}

async function retryLog(row: BotPushLog) {
  error.value = ''
  message.value = ''
  try {
    const result = await retryBotPushLog(row.id)
    message.value = `已重发，新批次：${result.pushKey || '—'}`
    await refreshLogs()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '重发失败'
  }
}

async function queryDelivery(row: BotPushLog) {
  if (!row.pushKey) return
  error.value = ''
  try {
    const parts = await getBotPushDelivery(row.pushKey)
    deliveryByKey[row.pushKey] = parts.length === 0
      ? '暂无出站记录'
      : parts.map((part) => `#${part.partNo} ${part.status}${part.errorCode ? ` ${part.errorCode}` : ''}（${part.attempts} 次）`).join('；')
  } catch (e) {
    error.value = e instanceof Error ? e.message : '查询发送状态失败'
  }
}

async function submitSchedule() {
  scheduleError.value = ''
  error.value = ''
  maybeAutoActor()
  const needsText = scheduleForm.mode === 'FIXED' ? scheduleForm.text.trim() : scheduleForm.prompt.trim()
  if (!scheduleForm.botId || !scheduleForm.targetId || !needsText || !scheduleForm.cronExpr.trim()) {
    scheduleError.value = '请选择 Bot、目标并填写固定文本/提示词和 cron'
    return
  }
  if (scheduleForm.mode === 'AGENT' && scheduleForm.targetType === 'group' && !scheduleForm.actorExternalUserId) {
    scheduleError.value = '请先选择「群生成归因用户（必填）」：额度和用量会记在该已绑定用户上'
    return
  }
  scheduleSaving.value = true
  error.value = ''
  message.value = ''
  try {
    const saved = await saveBotPushSchedule({
      scheduleId: scheduleForm.scheduleId.trim() || undefined,
      botId: scheduleForm.botId,
      targetType: scheduleForm.targetType,
      targetId: scheduleForm.targetId,
      text: scheduleForm.text.trim(),
      mode: scheduleForm.mode,
      prompt: scheduleForm.prompt.trim(),
      actorExternalUserId: scheduleForm.mode === 'AGENT' && scheduleForm.targetType === 'group'
        ? scheduleForm.actorExternalUserId
        : '',
      cronExpr: scheduleForm.cronExpr.trim(),
      timezone: scheduleForm.timezone.trim() || 'Asia/Shanghai',
      enabled: scheduleForm.enabled,
    })
    scheduleForm.scheduleId = saved.scheduleId
    message.value = `已保存定时推送：${saved.scheduleId}`
    await refreshSchedules()
  } catch (e) {
    scheduleError.value = e instanceof Error ? e.message : '保存定时推送失败'
  } finally {
    scheduleSaving.value = false
  }
}

async function toggleSchedule(row: BotPushSchedule) {
  error.value = ''
  message.value = ''
  try {
    await setBotPushScheduleEnabled(row.scheduleId, !row.enabled)
    message.value = row.enabled ? `已停用定时推送 ${row.scheduleId}` : `已启用定时推送 ${row.scheduleId}`
    await refreshSchedules()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '更新定时推送失败'
  }
}

function formatScheduleTime(value: string): string {
  if (!value) return '—'
  const date = new Date(value.endsWith('Z') ? value : `${value}Z`)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString()
}

async function sendPush() {
  if (!pushForm.botId || !pushForm.targetId || !pushForm.text.trim()) {
    error.value = '请选择 Bot、目标和填写推送文本'
    return
  }
  pushSending.value = true
  error.value = ''
  message.value = ''
  try {
    const result = await pushBotMessage({ ...pushForm, text: pushForm.text.trim() })
    message.value = `推送已接收（批次 ${result.pushKey || '—'}），请稍后查看 QQ 是否收到`
    pushForm.text = ''
    await refreshLogs()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '发送推送失败'
  } finally {
    pushSending.value = false
  }
}

async function refreshAll() {
  loading.value = true
  error.value = ''
  try {
    const [botRows, bindingRows, groupRows] = await Promise.all([
      listBots(),
      listBotBindings(bindingFilter.tenantId, bindingFilter.botId),
      listBotGroups(groupFilter.value),
    ])
    bots.value = botRows
    bindings.value = bindingRows
    groups.value = groupRows
    maybeAutoActor()
    await refreshSchedules()
    await refreshLogs()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载 Bot 数据失败'
  } finally {
    loading.value = false
  }
}

async function refreshBindings() {
  error.value = ''
  try {
    bindings.value = await listBotBindings(bindingFilter.tenantId, bindingFilter.botId)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载绑定失败'
  }
}

async function refreshGroups() {
  error.value = ''
  try {
    groups.value = await listBotGroups(groupFilter.value)
    maybeAutoActor()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载群白名单失败'
  }
}

function editGroup(row: BotGroup) {
  groupForm.botId = row.botId
  groupForm.externalGroupId = row.externalGroupId
  groupForm.name = row.name || ''
  groupForm.defaultActorExternalUserId = row.defaultActorExternalUserId || ''
  groupForm.enabled = row.enabled
  error.value = ''
  message.value = `正在编辑群白名单：${row.name || row.externalGroupId}（请在下方选择默认归因用户并保存）`
}

async function submitBot() {
  saving.value = true
  error.value = ''
  message.value = ''
  try {
    await saveBot({ ...botForm })
    message.value = `已保存 Bot：${botForm.botId}`
    await refreshAll()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存 Bot 失败'
  } finally {
    saving.value = false
  }
}

async function toggleBot(row: BotConfig) {
  error.value = ''
  message.value = ''
  try {
    await setBotEnabled(row.botId, !row.enabled)
    message.value = row.enabled ? `已停用 ${row.botId}` : `已启用 ${row.botId}`
    await refreshAll()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '更新 Bot 状态失败'
  }
}

async function removeBinding(row: BotBinding) {
  if (!window.confirm(`确认解绑 ${row.botName || row.botId} 的外部账号 ${row.externalUserId}？`)) {
    return
  }
  error.value = ''
  message.value = ''
  try {
    await deleteBotBinding(row.id)
    message.value = '已解绑'
    await refreshBindings()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '解绑失败'
  }
}

async function submitGroup() {
  saving.value = true
  error.value = ''
  message.value = ''
  try {
    await saveBotGroup({
      ...groupForm,
      defaultActorExternalUserId: groupForm.defaultActorExternalUserId.trim(),
    })
    message.value = `已保存群白名单：${groupForm.externalGroupId}`
    await refreshGroups()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存群白名单失败'
  } finally {
    saving.value = false
  }
}

async function toggleGroup(row: BotGroup) {
  error.value = ''
  message.value = ''
  try {
    await setBotGroupEnabled(row.id, !row.enabled)
    message.value = row.enabled ? '已停用该群' : '已启用该群'
    await refreshGroups()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '更新群状态失败'
  }
}

function channelLabel(channel: string): string {
  if (channel === 'wecom') return '企业微信'
  if (channel === 'wechat') return '微信公众号'
  if (channel === 'qq') return 'QQ 官方机器人'
  if (channel === 'weixin-ilink') return '微信 ClawBot（仅私聊）'
  return channel
}

onMounted(() => {
  void refreshAll()
})
</script>

<template>
  <div class="space-y-5 max-w-6xl">
    <div class="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h2 class="text-lg font-semibold">Bot 接入</h2>
        <p class="text-xs text-[var(--color-text-muted)]">
          配置 QQ / 微信 / 企业微信 Bot、查看外部账号绑定与群白名单。secretRef 只填环境变量/属性名，不填密钥。
          微信 ClawBot（weixin-ilink）通道仅支持与绑定账号的私聊被动回复，不支持群聊、主动推送与定时推送。
        </p>
      </div>
      <button
        type="button"
        class="rounded-md border border-slate-300 px-3 py-1.5 text-sm hover:bg-slate-50 disabled:opacity-50"
        :disabled="loading"
        @click="refreshAll"
      >
        {{ loading ? '刷新中…' : '刷新' }}
      </button>
    </div>

    <p v-if="message" class="text-sm text-emerald-700">{{ message }}</p>
    <p v-if="error" class="text-sm text-[var(--color-danger)]">{{ error }}</p>

    <section class="rounded-lg border border-slate-200 bg-white p-4 space-y-3">
      <h3 class="text-sm font-semibold">新增 / 更新 Bot 配置</h3>
      <div class="grid gap-3 md:grid-cols-3">
        <label class="text-xs text-[var(--color-text-muted)]">
          botId
          <input v-model="botForm.botId" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="wecom-test" />
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">
          tenantId
          <input v-model="botForm.tenantId" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="t1" />
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">
          渠道
          <select v-model="botForm.channel" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]">
            <option value="wecom">企业微信</option>
            <option value="wechat">微信公众号</option>
            <option value="qq">QQ 官方机器人</option>
            <option value="weixin-ilink">微信 ClawBot（仅私聊）</option>
          </select>
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">
          名称
          <input v-model="botForm.name" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="企微测试 Bot" />
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">
          secretRef（环境变量名）
          <input v-model="botForm.secretRef" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="BOT_WECOM_TEST_SIGNING_SECRET" />
        </label>
        <label class="flex items-center gap-2 text-xs text-[var(--color-text-muted)] md:pt-5">
          <input v-model="botForm.enabled" type="checkbox" />
          启用
        </label>
      </div>
      <button type="button" class="rounded-md bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50" :disabled="saving" @click="submitBot">
        {{ saving ? '保存中…' : '保存 Bot' }}
      </button>
    </section>

    <section class="rounded-lg border border-slate-200 bg-white p-4 space-y-3">
      <div>
        <h3 class="text-sm font-semibold">定时推送（固定文本 / 搭子生成）</h3>
        <p class="mt-1 text-xs text-[var(--color-text-muted)]">
          到点由 Dream-SaaS 管理进程推送：固定文本直接发；「搭子生成」会先按提示词调用 companion，再把生成内容主动发送到目标。单聊走个人会话/记忆；群聊走群级会话/记忆，并优先使用群白名单的「默认归因用户」作为额度归因用户（可在下方群白名单配置）。支持 5 段或 Spring 6 段 cron。微信 ClawBot（weixin-ilink）通道不支持定时推送，不在下方可选范围。
        </p>
      </div>
      <div class="grid gap-3 md:grid-cols-3">
        <label class="text-xs text-[var(--color-text-muted)]">Bot
          <select v-model="scheduleForm.botId" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" @change="onScheduleBotOrTypeChange">
            <option value="">请选择 Bot</option>
            <option v-for="bot in pushableBots" :key="bot.botId" :value="bot.botId">{{ bot.name }}（{{ bot.botId }}）</option>
          </select>
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">目标类型
          <select v-model="scheduleForm.targetType" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" @change="onScheduleBotOrTypeChange">
            <option value="single">单聊已绑定用户</option>
            <option value="group">白名单群</option>
          </select>
        </label>
        <label v-if="scheduleForm.mode === 'AGENT' && scheduleForm.targetType === 'group'" class="text-xs text-[var(--color-text-muted)]">
          群生成归因用户（必填）
          <select v-model="scheduleForm.actorExternalUserId" :class="['mt-1 w-full rounded border px-2 py-1.5 text-sm text-[var(--color-text-main)]', scheduleError && !scheduleForm.actorExternalUserId ? 'border-red-500' : 'border-slate-300']" @change="scheduleError = ''">
            <option value="">请选择已绑定该 Bot 的用户</option>
            <option v-for="item in scheduleSingleTargets" :key="item.id" :value="item.externalUserId">
              {{ item.externalUserId }}（平台用户 {{ item.userId }}）
            </option>
          </select>
          <span class="mt-1 block">群会话与群记忆走群级命名空间；额度和用量记在该归因用户上。</span>
          <span v-if="selectedScheduleGroup && !selectedScheduleGroup.defaultActorExternalUserId && !scheduleForm.actorExternalUserId" class="mt-1 block text-[var(--color-danger)]">
            该群白名单尚未配置默认归因用户：点击页面底部群白名单的「编辑」设置默认值，或直接在左侧「目标」旁选择本次归因用户。
          </span>
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">目标
          <select v-model="scheduleForm.targetId" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" @change="maybeAutoActor">
            <option value="">请选择目标</option>
            <template v-if="scheduleForm.targetType === 'single'">
              <option v-for="item in scheduleSingleTargets" :key="item.id" :value="item.externalUserId">
                {{ item.externalUserId }}（平台用户 {{ item.userId }}）
              </option>
            </template>
            <template v-else>
              <option v-for="item in scheduleGroupTargets" :key="item.id" :value="item.externalGroupId">
                {{ item.name || item.externalGroupId }}（{{ item.externalGroupId }}）
              </option>
            </template>
          </select>
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">cron
          <input v-model="scheduleForm.cronExpr" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="0 8 * * *" />
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">内容模式
          <select v-model="scheduleForm.mode" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" @change="onScheduleModeChange">
            <option value="FIXED">固定文本</option>
            <option value="AGENT">搭子生成（单聊 / 群聊）</option>
          </select>
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">时区
          <input v-model="scheduleForm.timezone" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="Asia/Shanghai" />
        </label>
        <label class="flex items-center gap-2 text-xs text-[var(--color-text-muted)] md:pt-5">
          <input v-model="scheduleForm.enabled" type="checkbox" />
          启用
        </label>
      </div>
      <label v-if="scheduleForm.mode === 'FIXED'" class="block text-xs text-[var(--color-text-muted)]">推送文本
        <textarea v-model="scheduleForm.text" rows="3" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="例如：早上好，今天也要记得吃早餐～"></textarea>
      </label>
      <label v-else class="block text-xs text-[var(--color-text-muted)]">提示词（到期调用 companion 生成，不会原样发送提示词）
        <textarea v-model="scheduleForm.prompt" rows="3" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="例如：根据我的长期记忆和最近的饮食偏好，给我一条今天的早餐/午餐建议，简短有趣。"></textarea>
      </label>
      <div class="flex flex-wrap items-center gap-2">
        <button type="button" class="rounded-md bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50" :disabled="scheduleSaving" @click="submitSchedule">
          {{ scheduleSaving ? '保存中…' : (scheduleForm.scheduleId ? '更新定时推送' : '新增定时推送') }}
        </button>
        <button type="button" class="rounded border border-slate-300 px-3 py-1.5 text-sm hover:bg-slate-50" @click="newSchedule">清空/新建</button>
        <span v-if="scheduleForm.scheduleId" class="font-mono text-xs text-[var(--color-text-muted)]">{{ scheduleForm.scheduleId }}</span>
      </div>
      <p v-if="scheduleError" class="text-sm text-[var(--color-danger)]">{{ scheduleError }}</p>
    </section>

    <section class="rounded-lg border border-slate-200 bg-white">
      <div class="flex items-center justify-between border-b border-slate-200 px-4 py-3">
        <div class="text-sm font-semibold">定时推送列表</div>
        <button type="button" class="rounded border border-slate-300 px-2 py-1 text-xs hover:bg-slate-50" @click="refreshSchedules">刷新列表</button>
      </div>
      <div class="overflow-x-auto">
        <table class="w-full text-left text-sm">
          <thead class="bg-slate-50 text-xs text-[var(--color-text-muted)]">
            <tr>
              <th class="px-3 py-2 font-medium">scheduleId</th>
              <th class="px-3 py-2 font-medium">Bot / 目标</th>
              <th class="px-3 py-2 font-medium">模式 / 内容</th>
              <th class="px-3 py-2 font-medium">cron / 时区</th>
              <th class="px-3 py-2 font-medium">下次触发</th>
              <th class="px-3 py-2 font-medium">最近触发</th>
              <th class="px-3 py-2 font-medium">状态</th>
              <th class="px-3 py-2 font-medium">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="pushSchedules.length === 0"><td colspan="8" class="px-3 py-6 text-center text-xs text-[var(--color-text-muted)]">暂无定时推送（需管理进程与迁移就绪）</td></tr>
            <tr v-for="row in pushSchedules" :key="row.scheduleId" class="border-t border-slate-100">
              <td class="px-3 py-2 font-mono text-xs">{{ row.scheduleId }}</td>
              <td class="px-3 py-2 text-xs">
                <div>{{ row.botId }}</div>
                <div class="text-[var(--color-text-muted)]">{{ row.targetType }} / {{ row.targetId }}</div>
              </td>
              <td class="max-w-xs px-3 py-2 text-xs">
                <div>{{ row.mode === 'AGENT' ? '搭子生成' : '固定文本' }}</div>
                <div class="whitespace-pre-wrap">{{ row.mode === 'AGENT' ? row.prompt : row.text }}</div>
                <div v-if="row.mode === 'AGENT' && row.targetType === 'group'" class="text-[var(--color-text-muted)]">归因用户：{{ row.actorExternalUserId || '—' }}</div>
              </td>
              <td class="px-3 py-2 text-xs">
                <div class="font-mono">{{ row.cronExpr }}</div>
                <div class="text-[var(--color-text-muted)]">{{ row.timezone }}</div>
              </td>
              <td class="px-3 py-2 text-xs">{{ formatScheduleTime(row.nextFireAt) }}</td>
              <td class="px-3 py-2 text-xs">
                {{ formatScheduleTime(row.lastFireAt) }}
                <div v-if="row.lastError" class="text-[var(--color-danger)]">{{ row.lastError }}</div>
              </td>
              <td class="px-3 py-2 text-xs">
                <span :class="row.enabled ? 'text-emerald-700' : 'text-[var(--color-text-muted)]'">{{ row.enabled ? '启用' : '停用' }}</span>
                <div v-if="row.lastStatus" class="text-[var(--color-text-muted)]">{{ row.lastStatus }}</div>
              </td>
              <td class="px-3 py-2 text-xs">
                <button type="button" class="text-[var(--color-brand-primary)] hover:underline" @click="editSchedule(row)">编辑</button>
                <button type="button" class="ml-2 text-[var(--color-brand-primary)] hover:underline" @click="toggleSchedule(row)">{{ row.enabled ? '停用' : '启用' }}</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="rounded-lg border border-slate-200 bg-white">
      <div class="border-b border-slate-200 px-4 py-3 text-sm font-semibold">Bot 列表</div>
      <div class="overflow-x-auto">
        <table class="w-full text-left text-sm">
          <thead class="bg-slate-50 text-xs text-[var(--color-text-muted)]">
            <tr>
              <th class="px-3 py-2 font-medium">botId</th>
              <th class="px-3 py-2 font-medium">租户</th>
              <th class="px-3 py-2 font-medium">渠道</th>
              <th class="px-3 py-2 font-medium">名称</th>
              <th class="px-3 py-2 font-medium">secretRef</th>
              <th class="px-3 py-2 font-medium">绑定数</th>
              <th class="px-3 py-2 font-medium">状态</th>
              <th class="px-3 py-2 font-medium">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="bots.length === 0"><td colspan="8" class="px-3 py-6 text-center text-xs text-[var(--color-text-muted)]">暂无 Bot 配置</td></tr>
            <tr v-for="row in bots" :key="row.botId" class="border-t border-slate-100">
              <td class="px-3 py-2 font-mono text-xs">{{ row.botId }}</td>
              <td class="px-3 py-2">{{ row.tenantId }}</td>
              <td class="px-3 py-2">{{ channelLabel(row.channel) }}</td>
              <td class="px-3 py-2">{{ row.name }}</td>
              <td class="px-3 py-2 font-mono text-xs">{{ row.secretRef || '—' }}</td>
              <td class="px-3 py-2">{{ row.bindings }}</td>
              <td class="px-3 py-2">
                <span :class="row.enabled ? 'text-emerald-700' : 'text-[var(--color-text-muted)]'">{{ row.enabled ? '启用' : '停用' }}</span>
              </td>
              <td class="px-3 py-2">
                <button type="button" class="text-xs text-[var(--color-brand-primary)] hover:underline" @click="toggleBot(row)">
                  {{ row.enabled ? '停用' : '启用' }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="rounded-lg border border-slate-200 bg-white p-4 space-y-3">
      <div>
        <h3 class="text-sm font-semibold">Bot 消息推送（主动触达）</h3>
        <p class="mt-1 text-xs text-[var(--color-text-muted)]">
          向已绑定单聊用户或已启用白名单群主动发送固定文本；主动消息没有原消息 msg_id，需要 QQ 平台支持主动消息权限。
          微信 ClawBot（weixin-ilink）通道不支持主动推送，不在下方可选范围。
        </p>
      </div>
      <div class="grid gap-3 md:grid-cols-3">
        <label class="text-xs text-[var(--color-text-muted)]">Bot
          <select v-model="pushForm.botId" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" @change="onPushBotOrTypeChange">
            <option value="">请选择 Bot</option>
            <option v-for="bot in pushableBots" :key="bot.botId" :value="bot.botId">{{ bot.name }}（{{ bot.botId }}）</option>
          </select>
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">目标类型
          <select v-model="pushForm.targetType" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" @change="onPushBotOrTypeChange">
            <option value="single">单聊已绑定用户</option>
            <option value="group">白名单群</option>
          </select>
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">目标
          <select v-model="pushForm.targetId" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]">
            <option value="">请选择目标</option>
            <template v-if="pushForm.targetType === 'single'">
              <option v-for="item in singleTargets" :key="item.id" :value="item.externalUserId">
                {{ item.externalUserId }}（平台用户 {{ item.userId }}）
              </option>
            </template>
            <template v-else>
              <option v-for="item in groupTargets" :key="item.id" :value="item.externalGroupId">
                {{ item.name || item.externalGroupId }}（{{ item.externalGroupId }}）
              </option>
            </template>
          </select>
        </label>
      </div>
      <label class="block text-xs text-[var(--color-text-muted)]">推送文本
        <textarea v-model="pushForm.text" rows="3" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="例如：今天的菜谱推荐已经准备好，回我“吃什么”开始选择"></textarea>
      </label>
      <button type="button" class="rounded-md bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50" :disabled="pushSending" @click="sendPush">
        {{ pushSending ? '发送中…' : '发送测试推送' }}
      </button>
    </section>

    <section class="rounded-lg border border-slate-200 bg-white">
      <div class="flex items-center justify-between border-b border-slate-200 px-4 py-3">
        <div class="text-sm font-semibold">推送记录（最近 100 条）</div>
        <button type="button" class="rounded border border-slate-300 px-2 py-1 text-xs hover:bg-slate-50" @click="refreshLogs">刷新记录</button>
      </div>
      <div class="overflow-x-auto">
        <table class="w-full text-left text-sm">
          <thead class="bg-slate-50 text-xs text-[var(--color-text-muted)]">
            <tr>
              <th class="px-3 py-2 font-medium">时间</th>
              <th class="px-3 py-2 font-medium">来源</th>
              <th class="px-3 py-2 font-medium">Bot / 目标</th>
              <th class="px-3 py-2 font-medium">文本</th>
              <th class="px-3 py-2 font-medium">入口结果</th>
              <th class="px-3 py-2 font-medium">pushKey</th>
              <th class="px-3 py-2 font-medium">实际出站状态</th>
              <th class="px-3 py-2 font-medium">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="pushLogs.length === 0"><td colspan="8" class="px-3 py-6 text-center text-xs text-[var(--color-text-muted)]">暂无推送记录</td></tr>
            <tr v-for="row in pushLogs" :key="row.id" class="border-t border-slate-100">
              <td class="px-3 py-2 text-xs">{{ formatScheduleTime(row.createdAt) }}</td>
              <td class="px-3 py-2 text-xs">
                <div>{{ sourceLabel(row.source) }}</div>
                <div v-if="row.scheduleId" class="font-mono text-[var(--color-text-muted)]">{{ row.scheduleId }}</div>
              </td>
              <td class="px-3 py-2 text-xs">
                <div>{{ row.botId }}</div>
                <div class="text-[var(--color-text-muted)]">{{ row.targetType }} / {{ row.targetId }}</div>
              </td>
              <td class="max-w-xs px-3 py-2 text-xs">{{ row.content }}</td>
              <td class="px-3 py-2 text-xs">
                <span :class="row.accepted ? 'text-emerald-700' : 'text-[var(--color-danger)]'">{{ row.status }}</span>
                <div v-if="row.errorMessage" class="text-[var(--color-danger)]">{{ row.errorMessage }}</div>
              </td>
              <td class="px-3 py-2 font-mono text-[11px]">{{ row.pushKey || '—' }}</td>
              <td class="px-3 py-2 text-xs">{{ row.pushKey ? (deliveryByKey[row.pushKey] || '点“查状态”') : '—' }}</td>
              <td class="px-3 py-2 text-xs">
                <button type="button" class="text-[var(--color-brand-primary)] hover:underline" @click="retryLog(row)">重试</button>
                <button v-if="row.pushKey" type="button" class="ml-2 text-[var(--color-brand-primary)] hover:underline" @click="queryDelivery(row)">查状态</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="rounded-lg border border-slate-200 bg-white">
      <div class="flex flex-wrap items-end gap-2 border-b border-slate-200 px-4 py-3">
        <h3 class="text-sm font-semibold">外部用户绑定</h3>
        <input v-model="bindingFilter.tenantId" class="ml-auto rounded border border-slate-300 px-2 py-1 text-xs" placeholder="按 tenantId 过滤" />
        <input v-model="bindingFilter.botId" class="rounded border border-slate-300 px-2 py-1 text-xs" placeholder="按 botId 过滤" />
        <button type="button" class="rounded border border-slate-300 px-2 py-1 text-xs hover:bg-slate-50" @click="refreshBindings">查询</button>
      </div>
      <div class="overflow-x-auto">
        <table class="w-full text-left text-sm">
          <thead class="bg-slate-50 text-xs text-[var(--color-text-muted)]">
            <tr>
              <th class="px-3 py-2 font-medium">租户</th>
              <th class="px-3 py-2 font-medium">渠道 / Bot</th>
              <th class="px-3 py-2 font-medium">外部账号</th>
              <th class="px-3 py-2 font-medium">平台用户</th>
              <th class="px-3 py-2 font-medium">绑定时间</th>
              <th class="px-3 py-2 font-medium">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="bindings.length === 0"><td colspan="6" class="px-3 py-6 text-center text-xs text-[var(--color-text-muted)]">暂无绑定</td></tr>
            <tr v-for="row in bindings" :key="row.id" class="border-t border-slate-100">
              <td class="px-3 py-2">{{ row.tenantId }}</td>
              <td class="px-3 py-2">{{ channelLabel(row.channel) }} / {{ row.botName || row.botId }}</td>
              <td class="px-3 py-2 font-mono text-xs">{{ row.externalUserId }}</td>
              <td class="px-3 py-2 font-mono text-xs">{{ row.userId }}</td>
              <td class="px-3 py-2 text-xs text-[var(--color-text-muted)]">{{ row.createdAt }}</td>
              <td class="px-3 py-2"><button type="button" class="text-xs text-[var(--color-danger)] hover:underline" @click="removeBinding(row)">解绑</button></td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="rounded-lg border border-slate-200 bg-white p-4 space-y-3">
      <h3 class="text-sm font-semibold">群白名单</h3>
      <div class="grid gap-3 md:grid-cols-5">
        <label class="text-xs text-[var(--color-text-muted)]">botId
          <input v-model="groupForm.botId" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="wecom-test" />
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">externalGroupId
          <input v-model="groupForm.externalGroupId" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="chatid" />
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">群名称
          <input v-model="groupForm.name" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]" placeholder="测试群" />
        </label>
        <label class="text-xs text-[var(--color-text-muted)]">默认归因用户（群生成用）
          <select v-model="groupForm.defaultActorExternalUserId" class="mt-1 w-full rounded border border-slate-300 px-2 py-1.5 text-sm text-[var(--color-text-main)]">
            <option value="">不设置（群生成需单条选择）</option>
            <option v-for="item in groupBindingTargets" :key="item.id" :value="item.externalUserId">
              {{ item.externalUserId }}（平台用户 {{ item.userId }}）
            </option>
          </select>
        </label>
        <label class="flex items-center gap-2 text-xs text-[var(--color-text-muted)] md:pt-5">
          <input v-model="groupForm.enabled" type="checkbox" />启用
        </label>
      </div>
      <button type="button" class="rounded-md bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm text-white disabled:opacity-50" :disabled="saving" @click="submitGroup">{{ saving ? '保存中…' : '保存群白名单' }}</button>
      <div class="overflow-x-auto">
        <table class="w-full text-left text-sm">
          <thead class="bg-slate-50 text-xs text-[var(--color-text-muted)]">
            <tr>
              <th class="px-3 py-2 font-medium">botId</th>
              <th class="px-3 py-2 font-medium">externalGroupId</th>
              <th class="px-3 py-2 font-medium">群名称</th>
              <th class="px-3 py-2 font-medium">默认归因用户</th>
              <th class="px-3 py-2 font-medium">状态</th>
              <th class="px-3 py-2 font-medium">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="groups.length === 0"><td colspan="6" class="px-3 py-6 text-center text-xs text-[var(--color-text-muted)]">暂无群白名单</td></tr>
            <tr v-for="row in groups" :key="row.id" class="border-t border-slate-100">
              <td class="px-3 py-2 font-mono text-xs">{{ row.botId }}</td>
              <td class="px-3 py-2 font-mono text-xs">{{ row.externalGroupId }}</td>
              <td class="px-3 py-2">{{ row.name || '—' }}</td>
              <td class="px-3 py-2 font-mono text-xs">{{ row.defaultActorExternalUserId || '—' }}</td>
              <td class="px-3 py-2"><span :class="row.enabled ? 'text-emerald-700' : 'text-[var(--color-text-muted)]'">{{ row.enabled ? '启用' : '停用' }}</span></td>
              <td class="px-3 py-2">
                <button type="button" class="text-xs text-[var(--color-brand-primary)] hover:underline" @click="editGroup(row)">编辑</button>
                <button type="button" class="ml-2 text-xs text-[var(--color-brand-primary)] hover:underline" @click="toggleGroup(row)">{{ row.enabled ? '停用' : '启用' }}</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <div class="flex gap-2">
      <input v-model="groupFilter" class="rounded border border-slate-300 px-2 py-1 text-xs" placeholder="按 botId 过滤群" />
      <button type="button" class="rounded border border-slate-300 px-2 py-1 text-xs hover:bg-slate-50" @click="refreshGroups">查询群</button>
    </div>
  </div>
</template>
