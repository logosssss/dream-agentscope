<script setup lang="ts">
/**
 * 管理端登录页。登录成功后写会话再回跳原页面。
 * 不复用壳层布局：这里没有导航，也没有就绪检查。
 */
import { loginAdmin } from '@/shared/api/auth-api'
import { saveSession } from '@/shared/auth/session'
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

const router = useRouter()
const route = useRoute()

const username = ref('')
const password = ref('')
const error = ref('')
const submitting = ref(false)

/** 提交登录。失败只显示后端文案，不猜原因。 */
async function submit() {
  if (submitting.value) {
    return
  }
  error.value = ''
  if (!username.value.trim() || !password.value) {
    error.value = '请输入用户名和密码'
    return
  }
  submitting.value = true
  try {
    const result = await loginAdmin(username.value, password.value)
    saveSession({
      token: result.token,
      expiresAt: result.expiresAt,
      username: result.username,
      displayName: result.displayName,
      role: result.role,
      mustChangePassword: result.mustChangePassword,
    })
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : ''
    await router.replace(safeRedirect(redirect))
  } catch (e) {
    error.value = e instanceof Error ? e.message : '登录失败'
  } finally {
    submitting.value = false
  }
}

/**
 * 登录后的回跳地址只允许站内、能匹配到真实页面的路径；旧地址（如本地开发打开 /ops）
 * 或站外地址一律回默认页 /tenants，避免登录成功后因无匹配路由而白屏。
 */
function safeRedirect(raw: string): string {
  if (!raw || !raw.startsWith('/') || raw.startsWith('//')) {
    return '/tenants'
  }
  try {
    const resolved = router.resolve(raw)
    if (resolved.matched.length === 0 || resolved.name === 'login') {
      return '/tenants'
    }
    return resolved.fullPath
  } catch {
    return '/tenants'
  }
}
</script>

<template>
  <div class="h-full flex items-center justify-center bg-slate-50 px-4">
    <form
      class="w-full max-w-sm space-y-4 rounded-lg border border-slate-200 bg-white p-6 shadow-sm"
      @submit.prevent="submit"
    >
      <h1 class="text-base font-semibold text-[var(--color-brand-primary)]">AgentScope 管理端</h1>
      <label class="block space-y-1 text-sm">
        <span class="text-[var(--color-text-muted)]">用户名</span>
        <input
          v-model="username"
          name="username"
          autocomplete="username"
          class="w-full rounded-md border border-slate-300 px-3 py-2 outline-none focus-visible:ring-2 focus-visible:ring-blue-400"
        />
      </label>
      <label class="block space-y-1 text-sm">
        <span class="text-[var(--color-text-muted)]">密码</span>
        <input
          v-model="password"
          type="password"
          name="password"
          autocomplete="current-password"
          class="w-full rounded-md border border-slate-300 px-3 py-2 outline-none focus-visible:ring-2 focus-visible:ring-blue-400"
        />
      </label>
      <p v-if="error" class="text-sm text-[var(--color-danger)]">{{ error }}</p>
      <button
        type="submit"
        class="w-full rounded-md bg-[var(--color-brand-primary)] px-3 py-2 text-sm font-medium text-white disabled:opacity-60"
        :disabled="submitting"
      >
        {{ submitting ? '登录中…' : '登录' }}
      </button>
      <p class="text-xs text-[var(--color-text-muted)]">
        账号由管理员在库里创建；没有账号请联系系统负责人。
      </p>
    </form>
  </div>
</template>
