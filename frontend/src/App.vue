<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, ApiError, messageFor, type Account, type Workspace } from './api'

const router = useRouter()
const account = ref<Account | null>(null)
const starting = ref(true)
const bootError = ref('')
const authError = ref('')
const authBusy = ref(false)
const username = ref('')
const password = ref('')
const businessDate = ref('')
const workspace = ref<Workspace | null>(null)
const workspaceLoading = ref(false)
const workspaceError = ref('')
let workspaceRequest: AbortController | undefined

const roleNames = { HQ: '总部', MANAGER: '店长', STAFF: '店员' }

function endSession() {
  workspaceRequest?.abort()
  workspaceLoading.value = false
  workspaceError.value = ''
  workspace.value = null
  businessDate.value = ''
  account.value = null
}

function sessionExpired() {
  if (!account.value) return
  endSession()
  authError.value = '登录已过期，请重新登录。'
  void api.csrf().catch(() => {})
}

async function refreshWorkspace() {
  if (!account.value) return
  workspaceRequest?.abort()
  const request = new AbortController()
  workspaceRequest = request
  workspaceLoading.value = true
  workspaceError.value = ''
  try {
    const data = await api.workspace(businessDate.value, request.signal)
    if (!request.signal.aborted) workspace.value = data
  } catch (error) {
    if (!request.signal.aborted) workspaceError.value = messageFor(error)
  } finally {
    if (!request.signal.aborted) workspaceLoading.value = false
  }
}

function changeDate(value: string) {
  if (businessDate.value === value) return
  businessDate.value = value
  void refreshWorkspace()
}

async function initialize() {
  starting.value = true
  bootError.value = ''
  try {
    await api.csrf()
    account.value = await api.session()
    void refreshWorkspace()
  } catch (error) {
    if (!(error instanceof ApiError && error.status === 401)) bootError.value = messageFor(error)
  } finally {
    starting.value = false
  }
}

async function login() {
  if (authBusy.value) return
  authBusy.value = true
  authError.value = ''
  try {
    await api.login(username.value.trim(), password.value)
    password.value = ''
    await initialize()
    if (!account.value && !bootError.value) authError.value = '登录未能建立会话，请检查浏览器 Cookie 设置后重试。'
  } catch (error) {
    authError.value = messageFor(error)
  } finally {
    authBusy.value = false
  }
}

async function logout() {
  if (authBusy.value) return
  authBusy.value = true
  authError.value = ''
  try {
    await api.logout()
    endSession()
    username.value = ''
    await router.replace('/')
    await api.csrf()
  } catch (error) {
    authError.value = messageFor(error)
  } finally {
    authBusy.value = false
  }
}

onMounted(() => {
  window.addEventListener('session-expired', sessionExpired)
  void initialize()
})

onUnmounted(() => {
  workspaceRequest?.abort()
  window.removeEventListener('session-expired', sessionExpired)
})
</script>

<template>
  <header class="app-bar">
    <div class="bar-content">
      <RouterLink v-if="account" class="brand" to="/" aria-label="巡班工作台">
        <span class="brand-mark" aria-hidden="true">巡</span>
        <span>巡班<span class="brand-divider"> · </span><span class="brand-detail">禾味面馆运营台</span></span>
      </RouterLink>
      <div v-else class="brand">
        <span class="brand-mark" aria-hidden="true">巡</span>
        <span>巡班 · 禾味面馆运营台</span>
      </div>
      <div v-if="account" class="account-bar">
        <span class="account-detail"><span>{{ roleNames[account.role] }}</span> {{ account.displayName }}</span>
        <button class="btn bar-button" type="button" :disabled="authBusy" @click="logout">退出登录</button>
      </div>
    </div>
  </header>

  <main v-if="starting || bootError" class="auth-main">
    <div v-if="starting" class="surface empty" role="status">正在连接工作台…</div>
    <div v-else class="surface auth-card">
      <h1>工作台暂时无法打开</h1>
      <p class="notice error" role="alert">{{ bootError }}</p>
      <button class="btn primary" type="button" @click="initialize">重试</button>
    </div>
  </main>

  <main v-else-if="!account" class="auth-main">
    <section class="surface auth-card" aria-labelledby="login-title">
      <div class="eyebrow">巡班工作台</div>
      <h1 id="login-title">登录</h1>
      <p class="auth-description">使用门店或总部账户登录。</p>
      <form class="login-form" @submit.prevent="login">
        <label for="username">账号</label>
        <input id="username" v-model="username" name="username" autocomplete="username" required :disabled="authBusy">
        <label for="password">密码</label>
        <input id="password" v-model="password" name="password" type="password" autocomplete="current-password" required :disabled="authBusy">
        <p v-if="authError" class="notice error" role="alert">{{ authError }}</p>
        <button class="btn primary" type="submit" :disabled="authBusy">{{ authBusy ? '正在登录…' : '登录' }}</button>
      </form>
    </section>
  </main>

  <main v-else class="app-main" :class="{ 'app-mobile': account.role !== 'HQ' }">
    <p v-if="authError" class="notice error" role="alert">{{ authError }}</p>
    <RouterView v-slot="{ Component, route }">
      <component
        :is="Component"
        v-if="route.name === 'workspace'"
        :account="account"
        :workspace="workspace"
        :loading="workspaceLoading"
        :error="workspaceError"
        :business-date="businessDate"
        @date-change="changeDate"
        @refresh="refreshWorkspace"
      />
      <component :is="Component" v-else :key="route.path" @changed="refreshWorkspace" />
    </RouterView>
  </main>
</template>
