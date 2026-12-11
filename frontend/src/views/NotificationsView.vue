<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { api, messageFor, type IssueNotification, type NotificationKind, type NotificationPage } from '../api'
import { formatDateTime } from '../presentation'

const route = useRoute()
const router = useRouter()
const emit = defineEmits<{
  'unread-count': [count: number]
  read: []
}>()

const labels: Record<NotificationKind, string> = {
  HANDOVER_REQUESTED: '待接手',
  REVIEW_REQUESTED: '待复核',
  FIX_RETURNED: '退回补改',
  ISSUE_CLOSED: '整改已通过',
  REASSIGNED: '店长转派',
  REPORT_ASSIGNED: '随手报待处理',
  ISSUE_OVERDUE: '异常逾期',
  ISSUE_ESCALATED: '超时升级',
}
const notices = ref<NotificationPage>()
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const actionError = ref('')
let activeRequest: AbortController | undefined
const filters = computed(() => {
  const page = Number(route.query.page)
  return { unreadOnly: route.query.unreadOnly === 'true', page: Number.isSafeInteger(page) && page > 0 ? page : 1 }
})
const lastPage = computed(() => notices.value ? Math.max(1, Math.ceil(notices.value.total / notices.value.pageSize)) : 1)

function setFilters(unreadOnly: boolean, page = 1) {
  void router.replace({
    name: 'notifications',
    query: { unreadOnly: unreadOnly ? 'true' : undefined, page: page > 1 ? String(page) : undefined },
  })
}

function changeUnreadFilter(event: Event) {
  setFilters((event.target as HTMLInputElement).checked)
}

async function load() {
  activeRequest?.abort()
  const request = new AbortController()
  activeRequest = request
  loading.value = true
  error.value = ''
  try {
    const result = await api.notifications(filters.value.unreadOnly, filters.value.page, request.signal)
    if (!request.signal.aborted) {
      notices.value = result
      emit('unread-count', result.unreadCount)
      if (result.page > lastPage.value) setFilters(filters.value.unreadOnly, lastPage.value)
    }
  } catch (cause) {
    if (!request.signal.aborted) error.value = messageFor(cause)
  } finally {
    if (activeRequest === request) {
      activeRequest = undefined
      loading.value = false
    }
  }
}

async function markRead(id?: string, reload = true) {
  if (saving.value) return false
  saving.value = true
  actionError.value = ''
  try {
    if (id) await api.readNotification(id)
    else await api.readAllNotifications()
    emit('read')
    if (reload && route.name === 'notifications') await load()
    return true
  } catch (cause) {
    actionError.value = messageFor(cause)
    return false
  } finally {
    saving.value = false
  }
}

function issueRoute(notice: IssueNotification) {
  return { path: '/issues/' + encodeURIComponent(notice.issueId), query: { ...route.query, from: 'notifications' } }
}

async function openIssue(event: MouseEvent, notice: IssueNotification) {
  if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
  event.preventDefault()
  if (saving.value) return
  if (!notice.readAt && !(await markRead(notice.id, false))) return
  if (route.name === 'notifications') await router.push(issueRoute(notice))
}

watch(filters, () => { if (route.name === 'notifications') void load() }, { immediate: true })
onUnmounted(() => activeRequest?.abort())
</script>

<template>
  <div class="notifications">
    <header class="page-heading">
      <h1>消息</h1>
    </header>
    <section class="surface inbox" aria-label="站内消息" :aria-busy="loading || saving">
      <header class="inbox-head">
        <label class="inbox-filter">
          <input type="checkbox" :checked="filters.unreadOnly" :disabled="saving" @change="changeUnreadFilter">
          仅看未读
        </label>
        <div class="inbox-actions">
          <button class="btn" type="button" :disabled="loading || saving" @click="load">刷新</button>
          <button class="btn" type="button" :disabled="!notices?.unreadCount || saving || loading" @click="markRead()">
            全部标为已读
          </button>
        </div>
      </header>

      <p v-if="actionError" class="notice error" role="alert">{{ actionError }}</p>
      <p v-if="error" class="notice error" role="alert">{{ error }}</p>
      <p v-else-if="loading" class="empty" role="status">正在读取消息…</p>
      <template v-else-if="notices">
        <ul v-if="notices.items.length" class="inbox-list">
          <li v-for="notice in notices.items" :key="notice.id" class="inbox-item" :class="{ unread: !notice.readAt }">
            <div class="inbox-item-main">
              <h2>
                <span v-if="notice.kind === 'ISSUE_ESCALATED'" class="escalation-icon" aria-hidden="true">↑</span>
                {{ labels[notice.kind] }} · {{ notice.issueTitle }}
              </h2>
              <p>
                {{ notice.issueCode }} · {{ notice.storeName }} ·
                <time :datetime="notice.createdAt">{{ formatDateTime(notice.createdAt, notice.storeZoneId) }}</time>
              </p>
            </div>
            <div class="inbox-actions">
              <button v-if="!notice.readAt" class="btn" type="button" :disabled="saving" @click="markRead(notice.id)">
                标为已读
              </button>
              <RouterLink v-slot="{ href }" :to="issueRoute(notice)" custom>
                <a class="btn" :href="href" @click="openIssue($event, notice)">查看异常</a>
              </RouterLink>
            </div>
          </li>
        </ul>
        <p v-else class="empty">{{ filters.unreadOnly ? '暂无未读消息。' : '暂无消息。' }}</p>
        <nav v-if="lastPage > 1" class="inbox-page" aria-label="消息分页">
          <button class="btn" type="button" :disabled="notices.page <= 1 || saving"
            @click="setFilters(filters.unreadOnly, notices.page - 1)">上一页</button>
          <span>第 {{ notices.page }} / {{ lastPage }} 页</span>
          <button class="btn" type="button" :disabled="notices.page >= lastPage || saving"
            @click="setFilters(filters.unreadOnly, notices.page + 1)">下一页</button>
        </nav>
      </template>
    </section>
  </div>
</template>

<style scoped>
.inbox { padding: 12px; }
.inbox-head, .inbox-item, .inbox-actions, .inbox-filter, .inbox-page {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.inbox-head, .inbox-item { justify-content: space-between; }
.inbox-head { margin-bottom: 10px; }
.inbox-list { padding: 0; margin: 0; list-style: none; }
.inbox-item { padding: 10px 6px; border-top: 1px solid var(--border-subtle); }
.inbox-item.unread { background: var(--brand-soft); }
.inbox-item-main { min-width: 0; }
.inbox-item h2 { margin: 0; font-size: 1rem; overflow-wrap: anywhere; }
.escalation-icon { display: inline-block; width: 1.4em; margin-inline-end: 4px; border-radius: 50%; text-align: center; color: var(--status-danger-fg); background: var(--status-danger-bg); }
.inbox-item p { margin: 4px 0 0; color: var(--ink-secondary); }
.inbox-page { margin: 10px 0 0; justify-content: center; }
.inbox .notice { margin: 0 0 8px; }
</style>
