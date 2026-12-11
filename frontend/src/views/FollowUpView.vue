<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { api, messageFor, type FollowUpQueue, type OpenIssueStatus, type Role } from '../api'
import { formatDateTime, ISSUE_SEVERITY_NAMES, ISSUE_SOURCE_NAMES, issueStatus, overdueDuration } from '../presentation'

const props = defineProps<{ role: Extract<Role, 'HQ' | 'MANAGER'> }>()
const route = useRoute()
const router = useRouter()
const queue = ref<FollowUpQueue>()
const loading = ref(false)
const error = ref('')
let activeRequest: AbortController | undefined

const stages: OpenIssueStatus[] = ['AWAITING_ACCEPTANCE', 'IN_PROGRESS', 'AWAITING_REVIEW']
const filters = computed(() => {
  const { storeId, status, overdueOnly, page } = route.query
  const pageNumber = Number(page)
  return {
    storeId: props.role === 'HQ' && typeof storeId === 'string' ? storeId : '',
    status: stages.find(stage => stage === status) ?? '',
    overdueOnly: overdueOnly !== 'false',
    page: Number.isSafeInteger(pageNumber) && pageNumber >= 1 ? pageNumber : 1,
  } as const
})
const lastPage = computed(() => queue.value ? Math.max(1, Math.ceil(queue.value.total / queue.value.pageSize)) : 1)

function updateFilters(change: Partial<typeof filters.value>) {
  const next = { ...filters.value, page: 1, ...change }
  void router.replace({
    name: 'follow-up',
    query: {
      storeId: next.storeId || undefined,
      status: next.status || undefined,
      overdueOnly: next.overdueOnly ? undefined : 'false',
      page: next.page > 1 ? String(next.page) : undefined,
    },
  })
}

async function load() {
  activeRequest?.abort()
  const request = new AbortController()
  activeRequest = request
  loading.value = true
  error.value = ''
  try {
    const result = await api.followUp(filters.value, request.signal)
    if (!request.signal.aborted) {
      queue.value = result
      if (result.page > lastPage.value) updateFilters({ page: lastPage.value })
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

function changeStore(event: Event) {
  updateFilters({ storeId: (event.target as HTMLSelectElement).value })
}

function changeStage(event: Event) {
  const value = (event.target as HTMLSelectElement).value
  updateFilters({ status: stages.find(stage => stage === value) ?? '' })
}

function changeOverdue(event: Event) {
  updateFilters({ overdueOnly: (event.target as HTMLInputElement).checked })
}

function issueLinkText(status: OpenIssueStatus) {
  if (props.role === 'HQ') return '查看异常单'
  return status === 'AWAITING_REVIEW' ? '查看并复核' : '查看并跟进'
}

watch(filters, () => { if (route.name === 'follow-up') void load() }, { immediate: true })
onUnmounted(() => activeRequest?.abort())
</script>

<template>
  <div class="follow-up">
    <header class="page-heading follow-heading">
      <div>
        <p class="eyebrow">{{ role === 'HQ' ? '总部工作台' : queue?.stores[0]?.storeName || '门店工作台' }}</p>
        <h1>异常跟进</h1>
        <p>查看未结异常的处理进度和截止时间。</p>
      </div>
      <button class="btn" type="button" :disabled="loading" @click="load">刷新</button>
    </header>

    <section v-if="queue?.stores.length" aria-labelledby="store-backlog">
      <h2 id="store-backlog">{{ role === 'HQ' ? '各店积压' : '本店积压' }}</h2>
      <ul class="store-grid">
        <li v-for="store in queue.stores" :key="store.storeId" class="surface backlog-card">
          <h3>{{ store.storeName }}</h3>
          <dl class="counts">
            <div><dt>未结</dt><dd>{{ store.openCount }}</dd></div>
            <div><dt>逾期</dt><dd :class="{ danger: store.overdueCount }">{{ store.overdueCount }}</dd></div>
          </dl>
          <p v-if="store.overdueCount" class="danger">最长逾期 {{ overdueDuration(store.maxOverdueMinutes) }}</p>
          <p>待接手 {{ store.awaitingAcceptance }} · 处理中 {{ store.inProgress }} · 待复核 {{ store.awaitingReview }}</p>
        </li>
      </ul>
    </section>

    <section class="surface queue" aria-labelledby="follow-queue-title" :aria-busy="loading">
      <header class="queue-heading">
        <div>
          <h2 id="follow-queue-title">未结异常</h2>
          <p v-if="queue && !loading && !error">符合筛选条件 {{ queue.total }} 单</p>
        </div>
        <div class="queue-filters">
          <div v-if="role === 'HQ'" class="queue-filter">
            <label for="follow-up-store">门店</label>
            <select id="follow-up-store" :value="filters.storeId" @change="changeStore">
              <option value="">全部门店</option>
              <option v-for="store in queue?.stores" :key="store.storeId" :value="store.storeId">{{ store.storeName }}</option>
            </select>
          </div>
          <div class="queue-filter">
            <label for="follow-up-status">处理状态</label>
            <select id="follow-up-status" :value="filters.status" @change="changeStage">
              <option value="">全部状态</option>
              <option v-for="status in stages" :key="status" :value="status">{{ issueStatus({ status }) }}</option>
            </select>
          </div>
          <label class="overdue-filter">
            <input type="checkbox" :checked="filters.overdueOnly" @change="changeOverdue" />
            仅看逾期
          </label>
        </div>
      </header>

      <p v-if="error" class="notice error" role="alert">{{ error }}</p>
      <p v-else-if="loading" class="empty" role="status">正在读取异常跟进…</p>
      <template v-else-if="queue">
        <ul v-if="queue.issues.length" class="queue-list">
          <li v-for="issue in queue.issues" :key="issue.id" class="queue-item">
            <div class="issue-main">
              <div class="issue-title">
                <h3>{{ issue.title }}</h3>
                <span class="badge">{{ issueStatus(issue) }}</span>
                <span class="badge" :data-severity="issue.severity">等级 {{ ISSUE_SEVERITY_NAMES[issue.severity ?? 'NORMAL'] }}</span>
                <span v-if="issue.overdue" class="badge overdue">逾期 {{ overdueDuration(issue.overdueMinutes) }}</span>
              </div>
              <p>{{ issue.code }} · {{ ISSUE_SOURCE_NAMES[issue.source] }} · {{ issue.storeName }} · 营业日 {{ issue.businessDate }}</p>
              <p>负责人 {{ issue.assignee.displayName }} · 截止 {{ formatDateTime(issue.dueAt, issue.storeZoneId) }}</p>
            </div>
            <RouterLink
              class="btn"
              :to="{ path: '/issues/' + encodeURIComponent(issue.id), query: { ...route.query, from: 'follow-up' } }"
            >{{ issueLinkText(issue.status) }}</RouterLink>
          </li>
        </ul>
        <p v-else class="empty">{{ filters.overdueOnly ? '当前筛选条件下暂无逾期异常' : '当前筛选条件下暂无未结异常' }}</p>
        <nav v-if="lastPage > 1" class="queue-pagination" aria-label="未结异常分页">
          <button class="btn" type="button" :disabled="queue.page <= 1" @click="updateFilters({ page: queue.page - 1 })">上一页</button>
          <span>第 {{ queue.page }} / {{ lastPage }} 页</span>
          <button class="btn" type="button" :disabled="queue.page >= lastPage" @click="updateFilters({ page: queue.page + 1 })">下一页</button>
        </nav>
      </template>
    </section>
  </div>
</template>

<style scoped>
.follow-up, .store-grid { display: grid; gap: 16px; }
.follow-heading, .queue-heading, .queue-item, .queue-filters, .counts, .issue-title, .queue-pagination {
  display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px;
}
.follow-heading, .queue-heading, .queue-item { justify-content: space-between; }
.follow-heading { margin: 0; }
h2 { margin: 0 0 8px; font-size: 1.05rem; }
h3 { margin: 0; font-size: 1rem; overflow-wrap: anywhere; }
.store-grid { grid-template-columns: repeat(auto-fit, minmax(min(100%, 235px), 1fr)); }
.store-grid, .queue-list { padding: 0; margin: 0; list-style: none; }
.backlog-card, .queue { padding: 14px; }
.counts { margin: 9px 0 6px; }
.counts div { display: flex; align-items: baseline; gap: 5px; }
.counts dd { margin: 0; font: 700 1.35rem/1.15 var(--font-mono); }
.backlog-card p, .queue p { color: var(--ink-secondary); margin: 4px 0 0; }
.backlog-card .danger, .danger { color: var(--status-danger-fg); }
.queue-heading { margin-bottom: 10px; }
.queue-heading h2 { margin: 0; }
.queue-filters { align-items: end; }
.queue-filter { display: grid; gap: 3px; color: var(--ink-secondary); }
.overdue-filter { align-self: end; display: flex; align-items: center; gap: 4px; min-height: 42px; }
.queue-item { padding-block: 12px; border-top: 1px solid var(--border-subtle); }
.issue-main { min-width: 0; }
.issue-title { gap: 4px 8px; }
.overdue { color: var(--status-danger-fg); background: var(--status-danger-bg); border-color: var(--status-danger-bd); }
[data-severity="HIGH"] { color: var(--status-warn-fg); background: var(--status-warn-bg); border-color: var(--status-warn-bd); }
[data-severity="CRITICAL"] { color: var(--status-danger-fg); background: var(--status-danger-bg); border-color: var(--status-danger-bd); }
.queue-pagination { justify-content: center; margin-top: 8px; }
.queue .notice { color: var(--status-danger-fg); }
</style>
