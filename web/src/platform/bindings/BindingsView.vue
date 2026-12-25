<script setup lang="ts">
/**
 * 绑定管理：生成一次性绑定码，查看/解绑自己的微信/企业微信 Bot 绑定。
 * 绑定码只在本页本次生成时展示，离开或刷新后不保留；服务端只存哈希。
 */
import { generateBindCode, listBotBindings, unbindBot, type BotBinding } from '@/shared/api/bot-api'
import { onMounted, ref } from 'vue'

const bindings = ref<BotBinding[]>([])
const loading = ref(false)
const generating = ref(false)
const error = ref('')
const message = ref('')
const currentCode = ref('')
const currentExpiry = ref('')

async function refresh() {
  loading.value = true
  error.value = ''
  try {
    bindings.value = await listBotBindings()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载绑定列表失败'
  } finally {
    loading.value = false
  }
}

async function createCode() {
  generating.value = true
  error.value = ''
  message.value = ''
  try {
    const result = await generateBindCode()
    currentCode.value = result.code
    currentExpiry.value = result.expiresAt
    message.value = '绑定码已生成，请在 10 分钟内到机器人单聊发送。'
  } catch (e) {
    error.value = e instanceof Error ? e.message : '生成绑定码失败'
  } finally {
    generating.value = false
  }
}

async function remove(binding: BotBinding) {
  if (!window.confirm(`确认解绑 ${binding.botName || binding.botId} 的外部账号 ${binding.externalUserId}？`)) {
    return
  }
  error.value = ''
  message.value = ''
  try {
    await unbindBot(binding.id)
    message.value = '已解绑。'
    await refresh()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '解绑失败'
  }
}

function channelLabel(channel: string): string {
  if (channel === 'wecom') return '企业微信'
  if (channel === 'wechat') return '微信公众号'
  if (channel === 'qq') return 'QQ 官方机器人'
  return channel
}

onMounted(() => {
  void refresh()
})
</script>

<template>
  <div class="h-full overflow-y-auto p-6">
    <div class="mx-auto max-w-4xl space-y-5">
      <div class="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 class="text-xl font-semibold">绑定管理</h1>
          <p class="mt-1 text-sm text-[var(--color-text-muted)]">
            将 QQ / 微信 / 企业微信账号绑定到当前平台账号。绑定后，在机器人单聊中发送
            <span class="font-medium">绑定 &lt;绑定码&gt;</span> 即可使用智能搭子。
          </p>
        </div>
        <button
          type="button"
          class="rounded-md border border-slate-300 px-3 py-1.5 text-sm hover:bg-slate-50 disabled:opacity-50"
          :disabled="loading"
          @click="refresh"
        >
          {{ loading ? '刷新中…' : '刷新' }}
        </button>
      </div>

      <section class="rounded-lg border border-slate-200 bg-white p-4">
        <div class="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 class="text-base font-semibold">生成绑定码</h2>
            <p class="mt-1 text-xs text-[var(--color-text-muted)]">
              一次性使用，10 分钟内有效；同一账号每小时最多生成 5 个。
            </p>
          </div>
          <button
            type="button"
            class="rounded-md bg-[var(--color-brand-primary)] px-3 py-1.5 text-sm font-medium text-white hover:opacity-90 disabled:opacity-50"
            :disabled="generating"
            @click="createCode"
          >
            {{ generating ? '生成中…' : '生成绑定码' }}
          </button>
        </div>
        <div v-if="currentCode" class="mt-4 rounded-md border border-blue-200 bg-blue-50 p-3">
          <p class="text-xs text-blue-700">绑定码（只显示本次）</p>
          <p class="mt-1 select-all font-mono text-2xl font-bold tracking-widest text-blue-900">
            {{ currentCode }}
          </p>
          <p class="mt-2 text-xs text-blue-800">
            请在机器人单聊中发送：<span class="font-mono font-semibold">绑定 {{ currentCode }}</span>
          </p>
          <p class="mt-1 text-[11px] text-blue-700">过期时间：{{ currentExpiry }}</p>
        </div>
      </section>

      <p v-if="message" class="text-sm text-emerald-700">{{ message }}</p>
      <p v-if="error" class="text-sm text-[var(--color-danger)]">{{ error }}</p>

      <section class="rounded-lg border border-slate-200 bg-white">
        <div class="border-b border-slate-200 px-4 py-3">
          <h2 class="text-base font-semibold">已绑定的渠道</h2>
        </div>
        <div class="overflow-x-auto">
          <table class="w-full text-left text-sm">
            <thead class="bg-slate-50 text-xs text-[var(--color-text-muted)]">
              <tr>
                <th class="px-3 py-2 font-medium">渠道</th>
                <th class="px-3 py-2 font-medium">Bot</th>
                <th class="px-3 py-2 font-medium">外部账号</th>
                <th class="px-3 py-2 font-medium">绑定时间</th>
                <th class="px-3 py-2 font-medium">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="bindings.length === 0">
                <td colspan="5" class="px-3 py-8 text-center text-xs text-[var(--color-text-muted)]">
                  还没有绑定 QQ / 微信 / 企业微信账号
                </td>
              </tr>
              <tr v-for="item in bindings" :key="item.id" class="border-t border-slate-100">
                <td class="px-3 py-2">{{ channelLabel(item.channel) }}</td>
                <td class="px-3 py-2">{{ item.botName || item.botId }}</td>
                <td class="px-3 py-2 font-mono text-xs">{{ item.externalUserId }}</td>
                <td class="px-3 py-2 text-xs text-[var(--color-text-muted)]">{{ item.createdAt }}</td>
                <td class="px-3 py-2">
                  <button
                    type="button"
                    class="text-xs text-[var(--color-danger)] hover:underline"
                    @click="remove(item)"
                  >
                    解绑
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="rounded-lg border border-slate-200 bg-slate-50 p-4 text-xs leading-relaxed text-[var(--color-text-muted)]">
        <p>
          群聊规则：群内必须 @机器人 才处理；群必须由管理员开通白名单；触发者需要先完成上述单聊绑定。
          群聊使用独立群级会话，不读写任何人的个人长期记忆；额度与运行记录归触发者。
        </p>
      </section>
    </div>
  </div>
</template>
