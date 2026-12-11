<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { api, ApiError, messageFor, type Account, type Workspace } from './api'

const router = useRouter()
const account = ref<Account | null>(null)
const starting = ref(true)
const bootError = ref('')
const authError = ref('')
const authNotice = ref('')
const authBusy = ref(false)
const username = ref('')
const password = ref('')
const businessDate = ref('')
const workspace = ref<Workspace | null>(null)
const workspaceLoading = ref(false)
const workspaceError = ref('')
let workspaceRequest: AbortController | undefined
let unreadRequest: AbortController | undefined
let unreadTimer: number | undefined
const unreadCount = ref(0)
const storeMember = computed(() => account.value?.role === 'STAFF' || account.value?.role === 'MANAGER')
const canReadNotifications = computed(() => storeMember.value && !account.value?.mustChangePassword)
const planningRole = computed(() => account.value?.role === 'HQ' || account.value?.role === 'SUPERVISOR' ? account.value.role : undefined)
const reportRole = computed(() => account.value?.role === 'HQ' || account.value?.role === 'MANAGER' ? account.value.role : undefined)
const canAdminister = computed(() => account.value?.role === 'HQ' && account.value.canManage)
const printReportRoute = computed(() => router.currentRoute.value.name === 'issue-print-report')
const UNREAD_REFRESH_MS = 60_000
const MAX_UNREAD_BADGE = 99

const roleNames = { HQ: '总部', MANAGER: '店长', STAFF: '店员', SUPERVISOR: '区域督导' }
const editingPassword = ref(false)
const currentPassword = ref('')
const newPassword = ref('')
const confirmedPassword = ref('')

function endSession() {
  workspaceRequest?.abort()
  workspaceLoading.value = false
  workspaceError.value = ''
  workspace.value = null
  businessDate.value = ''
  account.value = null
  resetPasswordForm()
}

function resetPasswordForm() {
  editingPassword.value = false
  currentPassword.value = ''
  newPassword.value = ''
  confirmedPassword.value = ''
}

function sessionExpired() {
  if (!account.value) return
  endSession()
  authError.value = '登录已过期，请重新登录。'
  void api.csrf().catch(() => {})
}

async function refreshUnread() {
  if (!canReadNotifications.value) return
  unreadRequest?.abort()
  const request = new AbortController()
  unreadRequest = request
  try {
    const result = await api.notificationUnreadCount(request.signal)
    if (!request.signal.aborted) unreadCount.value = result.unreadCount
  } catch {
    // 未读数暂不可用时，保留消息入口和先前显示的数字。
  } finally {
    if (unreadRequest === request) unreadRequest = undefined
  }
}

function refreshVisibleUnread() {
  if (document.visibilityState === 'visible') void refreshUnread()
}

function showUnread(count: number) {
  if (!canReadNotifications.value) return
  unreadRequest?.abort()
  unreadCount.value = count
}

watch(account, () => {
  unreadRequest?.abort()
  unreadCount.value = 0
  void refreshUnread()
}, { flush: 'sync' })

async function refreshWorkspace(background = false) {
  if (!account.value || account.value.mustChangePassword) return
  if (background && workspaceRequest) return
  workspaceRequest?.abort()
  const request = new AbortController()
  workspaceRequest = request
  if (!background) {
    workspaceLoading.value = true
    workspaceError.value = ''
  }
  try {
    const data = await api.workspace(businessDate.value, request.signal)
    if (!request.signal.aborted) workspace.value = data
  } catch (error) {
    if (!background && !request.signal.aborted) workspaceError.value = messageFor(error)
  } finally {
    if (workspaceRequest === request) {
      workspaceRequest = undefined
      workspaceLoading.value = false
    }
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
  authNotice.value = ''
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

function openPasswordForm() {
  authError.value = ''
  editingPassword.value = true
}

function cancelPasswordChange() {
  authError.value = ''
  resetPasswordForm()
}

async function changePassword() {
  if (authBusy.value) return
  authError.value = ''
  if (newPassword.value !== confirmedPassword.value) {
    authError.value = '两次输入的新密码不一致。'
    return
  }
  if (new TextEncoder().encode(newPassword.value).length > 72) {
    authError.value = '新密码不能超过 72 个字节。'
    return
  }
  authBusy.value = true
  try {
    await api.changePassword({ currentPassword: currentPassword.value, newPassword: newPassword.value })
    endSession()
    authNotice.value = '密码已修改，请使用新密码登录。'
    await router.replace('/')
    await api.csrf()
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
  document.addEventListener('visibilitychange', refreshVisibleUnread)
  unreadTimer = window.setInterval(refreshVisibleUnread, UNREAD_REFRESH_MS)
  void initialize()
})

onUnmounted(() => {
  workspaceRequest?.abort()
  unreadRequest?.abort()
  window.clearInterval(unreadTimer)
  document.removeEventListener('visibilitychange', refreshVisibleUnread)
  window.removeEventListener('session-expired', sessionExpired)
})
</script>

<template>
  <header class="app-bar" :class="{ 'print-report-navigation': printReportRoute }">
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
        <RouterLink v-if="planningRole && !account.mustChangePassword" class="btn bar-button" to="/planning">检查计划</RouterLink>
        <RouterLink v-if="reportRole && !account.mustChangePassword" class="btn bar-button" to="/follow-up">异常跟进</RouterLink>
        <RouterLink v-if="reportRole && !account.mustChangePassword" class="btn bar-button" to="/issue-archive">异常档案</RouterLink>
        <RouterLink v-if="reportRole && !account.mustChangePassword" class="btn bar-button" to="/reports/weekly">门店周报</RouterLink>
        <RouterLink v-if="canReadNotifications" class="btn bar-button" to="/notifications"
          :aria-label="unreadCount ? `消息，未读 ${unreadCount} 条` : '消息'">
          消息<span v-if="unreadCount" class="unread-badge" aria-hidden="true">
            {{ unreadCount > MAX_UNREAD_BADGE ? `${MAX_UNREAD_BADGE}+` : unreadCount }}
          </span>
        </RouterLink>
        <RouterLink v-if="canAdminister && !account.mustChangePassword" class="btn bar-button" to="/admin">门店与账号</RouterLink>
        <button v-if="!account.mustChangePassword && !editingPassword" class="btn bar-button" type="button" :disabled="authBusy" @click="openPasswordForm">修改密码</button>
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
        <p v-if="authNotice" class="notice" role="status">{{ authNotice }}</p>
        <p v-if="authError" class="notice error" role="alert">{{ authError }}</p>
        <button class="btn primary" type="submit" :disabled="authBusy">{{ authBusy ? '正在登录…' : '登录' }}</button>
      </form>
    </section>
  </main>

  <main v-else-if="account.mustChangePassword || editingPassword" class="auth-main">
    <section class="surface auth-card" aria-labelledby="change-password-title">
      <h1 id="change-password-title">修改密码</h1>
      <p class="auth-description">{{ account.mustChangePassword ? '请先修改临时密码，再进入工作台。' : '修改后，请使用新密码重新登录。' }}</p>
      <form class="login-form" @submit.prevent="changePassword">
        <label for="current-password">当前密码</label>
        <input id="current-password" v-model="currentPassword" type="password" autocomplete="current-password" required :disabled="authBusy">
        <label for="new-password">新密码</label>
        <input id="new-password" v-model="newPassword" type="password" autocomplete="new-password" required minlength="10" :disabled="authBusy">
        <label for="confirm-new-password">确认新密码</label>
        <input id="confirm-new-password" v-model="confirmedPassword" type="password" autocomplete="new-password" required minlength="10" :disabled="authBusy">
        <p v-if="authError" class="notice error" role="alert">{{ authError }}</p>
        <button class="btn primary" type="submit" :disabled="authBusy">保存新密码</button>
        <button v-if="!account.mustChangePassword" class="btn" type="button" :disabled="authBusy" @click="cancelPasswordChange">取消</button>
      </form>
    </section>
  </main>

  <main v-else class="app-main" :class="{ 'app-mobile': storeMember, 'print-report-main': printReportRoute }">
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
        @refresh-routine="refreshWorkspace(true)"
      />
      <template v-else-if="route.name === 'admin'">
        <component :is="Component" v-if="canAdminister" @changed="refreshWorkspace" />
        <div v-else class="notice error" role="alert">此账号没有管理门店与账号的权限。</div>
      </template>
      <template v-else-if="route.name === 'planning'">
        <component :is="Component" v-if="planningRole" :role="planningRole" @changed="refreshWorkspace" />
        <div v-else class="notice error" role="alert">总部账号可以配置检查模板和计划，区域督导可以批量管理片区计划。</div>
      </template>
      <template v-else-if="route.name === 'follow-up'">
        <component :is="Component" v-if="reportRole" :role="reportRole" />
        <div v-else class="notice error" role="alert">总部和店长可以查看异常跟进。</div>
      </template>
      <template v-else-if="route.name === 'issue-archive' || route.name === 'issue-print-report'">
        <component :is="Component" v-if="reportRole" :key="account.id"
          :role="route.name === 'issue-archive' ? reportRole : undefined" />
        <div v-else class="notice error" role="alert">总部和店长可以查看异常档案与整改报告。</div>
      </template>
      <template v-else-if="route.name === 'weekly-report'">
        <component :is="Component" v-if="reportRole" :role="reportRole" />
        <div v-else class="notice error" role="alert">总部和店长可以查看门店周报。</div>
      </template>
      <template v-else-if="route.name === 'notifications'">
        <component :is="Component" v-if="canReadNotifications" @unread-count="showUnread" @read="refreshUnread" />
        <div v-else class="notice error" role="alert">店员和店长可以查看站内消息。</div>
      </template>
      <template v-else-if="route.name === 'issue-report'">
        <component :is="Component" v-if="storeMember" :key="account.id" :account="account" @changed="refreshWorkspace" />
        <div v-else class="notice error" role="alert">店员和店长可以上报本店异常。</div>
      </template>
      <component
        :is="Component"
        v-else-if="route.name === 'inspection'"
        :key="JSON.stringify([account.id, route.path])"
        :account-id="account.id"
        @changed="refreshWorkspace"
      />
      <component :is="Component" v-else :key="route.path" :can-print-report="!!reportRole" @changed="refreshWorkspace" />
    </RouterView>
  </main>
</template>

<style scoped>
.account-bar { flex-wrap: wrap; justify-content: flex-end; }
@media print {
  .print-report-navigation { display: none; }
  .print-report-main { width: auto; margin: 0; padding: 0; }
}
.unread-badge {
  min-width: 19px;
  padding: 0 4px;
  border-radius: 8px;
  background: var(--brand-soft);
  color: var(--brand-hover);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
</style>
