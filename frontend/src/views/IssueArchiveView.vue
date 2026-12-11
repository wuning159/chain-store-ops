<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { api, ISSUE_PRINT_REPORT_LIMIT, messageFor, type IssueArchive, type IssueStatus, type Role } from '../api'
import { formatDateTime, ISSUE_SEVERITY_NAMES, ISSUE_SOURCE_NAMES, issueStatus } from '../presentation'

const props = defineProps<{ role: Extract<Role, 'HQ' | 'MANAGER'> }>()
const route = useRoute()
const router = useRouter()
const archive = ref<IssueArchive>()
const error = ref('')
const loading = ref(false)
const selection = ref<string[]>([])
let activeRequest: AbortController | undefined
const MAX_SEARCH_LENGTH = 80
const statuses: IssueStatus[] = ['IN_PROGRESS', 'AWAITING_ACCEPTANCE', 'AWAITING_REVIEW', 'CLOSED']

function queryText(key: string) {
  const value = route.query[key]
  return typeof value === 'string' ? value : ''
}

const filters = computed(() => ({
  storeId: props.role === 'HQ' ? queryText('storeId') : '',
  from: queryText('from'),
  through: queryText('through'),
  status: queryText('status'),
  source: queryText('source'),
  severity: queryText('severity'),
  q: queryText('q'),
}))
const form = ref({ ...filters.value })
const lastPage = computed(() => archive.value ? Math.max(1, Math.ceil(archive.value.total / archive.value.pageSize)) : 1)

function reportRoute(ids: string[]) {
  return { name: 'issue-print-report', query: { ...route.query, ids } }
}

function filterQuery(values: typeof filters.value) {
  return Object.fromEntries(Object.entries({ ...values, q: values.q.trim() }).filter(([, value]) => value.length))
}

async function applyFilters(values: typeof filters.value = form.value, page = 1) {
  const query = { ...filterQuery(values), page: page > 1 ? String(page) : undefined }
  const next = { name: 'issue-archive', query }
  if (router.resolve(next).fullPath === route.fullPath) await load()
  else await router.replace(next)
}

async function load() {
  activeRequest?.abort()
  const request = new AbortController()
  activeRequest = request
  selection.value = []
  loading.value = true
  error.value = ''
  try {
    const page = queryText('page')
    const result = await api.issueArchive({ ...filterQuery(filters.value), ...(page ? { page } : {}) }, request.signal)
    if (request.signal.aborted) return
    archive.value = result
    if (result.page > lastPage.value) void applyFilters(filters.value, lastPage.value)
  } catch (cause) {
    if (!request.signal.aborted) error.value = messageFor(cause)
  } finally {
    if (activeRequest === request) {
      activeRequest = undefined
      loading.value = false
    }
  }
}

watch(() => route.fullPath, () => {
  if (route.name !== 'issue-archive') return
  form.value = { ...filters.value }
  void load()
}, { immediate: true })
onUnmounted(() => activeRequest?.abort())
</script>

<template>
  <div class="issue-archive">
    <header class="page-heading">
      <h1>异常档案</h1>
      <p v-if="role === 'MANAGER' && archive?.stores[0]">{{ archive.stores[0].name }}</p>
    </header>

    <form class="surface archive-filters" aria-label="档案筛选" @submit.prevent="applyFilters()">
      <div v-if="role === 'HQ'" class="archive-field">
        <label for="archive-store">门店</label>
        <select id="archive-store" v-model="form.storeId">
          <option value="">全部门店</option>
          <option v-for="store in archive?.stores" :key="store.id" :value="store.id">{{ store.name }}</option>
        </select>
      </div>
      <label>起始营业日<input v-model="form.from" type="date" :max="form.through || undefined"></label>
      <label>结束营业日<input v-model="form.through" type="date" :min="form.from || undefined"></label>
      <div class="archive-field">
        <label for="archive-status">处理状态</label>
        <select id="archive-status" v-model="form.status">
          <option value="">全部状态</option>
          <option v-for="status in statuses" :key="status" :value="status">{{ issueStatus({ status }) }}</option>
        </select>
      </div>
      <div class="archive-field">
        <label for="archive-source">来源</label>
        <select id="archive-source" v-model="form.source">
          <option value="">全部来源</option>
          <option v-for="(label, source) in ISSUE_SOURCE_NAMES" :key="source" :value="source">{{ label }}</option>
        </select>
      </div>
      <div class="archive-field">
        <label for="archive-severity">异常等级</label>
        <select id="archive-severity" v-model="form.severity">
          <option value="">全部等级</option>
          <option v-for="(label, severity) in ISSUE_SEVERITY_NAMES" :key="severity" :value="severity">{{ label }}</option>
        </select>
      </div>
      <label>搜索关键词<input v-model="form.q" type="search" :maxlength="MAX_SEARCH_LENGTH" placeholder="异常编号、标题或区域"></label>
      <button class="btn primary" type="submit" :disabled="loading">查询</button>
    </form>

    <section class="surface archive-results" aria-labelledby="archive-title" :aria-busy="loading">
      <header class="archive-toolbar">
        <div>
          <h2 id="archive-title">档案记录</h2>
          <p v-if="archive && !loading && !error">共 {{ archive.total }} 单</p>
        </div>
        <div class="archive-batch">
          <span aria-live="polite">本页已选 {{ selection.length }} / {{ ISSUE_PRINT_REPORT_LIMIT }} 单</span>
          <button type="button" class="btn" :disabled="!selection.length || loading"
            @click="router.push(reportRoute(selection))">查看所选报告</button>
        </div>
      </header>
      <p v-if="error" class="notice error" role="alert">{{ error }}</p>
      <p v-else-if="loading" class="empty" role="status">正在读取异常档案…</p>
      <template v-else-if="archive">
        <ul v-if="archive.issues.length" class="archive-list">
          <li v-for="issue in archive.issues" :key="issue.id" class="archive-item">
            <label class="archive-select">
              <input v-model="selection" type="checkbox" :value="issue.id" :aria-label="`选择异常 ${issue.code}`"
                :disabled="selection.length >= ISSUE_PRINT_REPORT_LIMIT && !selection.includes(issue.id)">
            </label>
            <div class="archive-summary">
              <div class="archive-item-title">
                <h3>{{ issue.title }}</h3>
                <span class="badge">{{ issueStatus(issue) }}</span>
                <span class="badge">等级 {{ ISSUE_SEVERITY_NAMES[issue.severity] }}</span>
              </div>
              <p>{{ issue.code }} · {{ issue.storeName }} · {{ issue.area }} · {{ ISSUE_SOURCE_NAMES[issue.source] }}</p>
              <p>营业日 {{ issue.businessDate }} · 发现于 {{ formatDateTime(issue.foundAt, issue.storeZoneId) }}</p>
            </div>
            <div class="archive-actions">
              <RouterLink class="btn" :to="{ path: `/issues/${encodeURIComponent(issue.id)}`, query: { ...route.query, archive: 'true' } }">查看异常单</RouterLink>
              <RouterLink class="btn" :to="reportRoute([issue.id])">查看整改报告</RouterLink>
            </div>
          </li>
        </ul>
        <p v-else class="empty">当前筛选条件下暂无异常档案。</p>
        <nav v-if="lastPage > 1" class="archive-pagination" aria-label="异常档案分页">
          <button type="button" class="btn" :disabled="archive.page <= 1"
            @click="applyFilters(filters, archive.page - 1)">上一页</button>
          <span>第 {{ archive.page }} / {{ lastPage }} 页</span>
          <button type="button" class="btn" :disabled="archive.page >= lastPage"
            @click="applyFilters(filters, archive.page + 1)">下一页</button>
        </nav>
      </template>
    </section>
  </div>
</template>

<style scoped>
.issue-archive, .archive-filters { display: grid; gap: 12px; }
.issue-archive .page-heading { margin-bottom: 0; }
.archive-filters, .archive-results { padding: 14px; }
.archive-filters { grid-template-columns: repeat(auto-fit, minmax(min(100%, 150px), 1fr)); align-items: end; }
.archive-filters > label, .archive-field { display: grid; gap: 3px; min-width: 0; }
.archive-filters input, .archive-filters select { min-width: 0; width: 100%; }
.archive-filters .btn { justify-self: start; }
.archive-toolbar, .archive-batch, .archive-item-title, .archive-actions, .archive-pagination {
  display: flex; flex-wrap: wrap; align-items: center; gap: 8px;
}
.archive-toolbar { justify-content: space-between; margin-bottom: 8px; }
.archive-toolbar h2, .archive-summary h3 { margin: 0; font-size: 1.05rem; }
.archive-toolbar p, .archive-summary p { margin: 4px 0 0; color: var(--ink-secondary); }
.archive-summary { min-width: 0; overflow-wrap: anywhere; }
.archive-list { list-style: none; padding: 0; margin: 0; }
.archive-item { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; align-items: start; gap: 8px; padding: 12px 0; border-top: 1px solid var(--border-subtle); }
.archive-select { display: grid; place-items: center; width: 36px; min-height: 36px; cursor: pointer; }
.archive-pagination { justify-content: center; padding-top: 8px; }
@media (max-width: 600px) {
  .archive-item { grid-template-columns: auto minmax(0, 1fr); }
  .archive-actions { grid-column: 2; }
}
</style>
