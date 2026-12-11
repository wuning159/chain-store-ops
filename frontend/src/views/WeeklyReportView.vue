<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { api, messageFor, type Role, type WeeklyReport } from '../api'

const props = defineProps<{ role: Extract<Role, 'HQ' | 'MANAGER'> }>()
const route = useRoute()
const router = useRouter()
const report = ref<WeeklyReport>()
const loading = ref(false)
const error = ref('')
const exporting = ref(false)
const exportError = ref('')
let activeRequest: AbortController | undefined
let activeExport: AbortController | undefined

const columns = [
  { key: 'missedCount', label: '漏检' },
  { key: 'onTimeCount', label: '按时提交' },
  { key: 'lateCount', label: '迟交' },
  { key: 'pendingCount', label: '未到期' },
  { key: 'issueCount', label: '检查异常' },
  { key: 'openIssueCount', label: '检查异常未结' },
  { key: 'adHocIssueCount', label: '随手报' },
  { key: 'openAdHocIssueCount', label: '随手报未结' },
] as const

const filters = computed(() => {
  const { weekStart, storeId } = route.query
  return {
    weekStart: typeof weekStart === 'string' ? weekStart : '',
    storeId: props.role === 'HQ' && typeof storeId === 'string' ? storeId : '',
  }
})

const completion = computed(() => {
  const stats = report.value?.summary
  if (!stats) return { submitted: 0, counted: 0, rate: '—' }
  const submitted = stats.onTimeCount + stats.lateCount
  const counted = submitted + stats.missedCount
  return { submitted, counted, rate: counted ? Math.round(submitted * 100 / counted) + '%' : '—' }
})

function updateFilters(change: Partial<typeof filters.value>) {
  const next = { ...filters.value, ...change }
  void router.replace({
    name: 'weekly-report',
    query: { weekStart: next.weekStart || undefined, storeId: next.storeId || undefined },
  })
}

function changeDate(event: Event) {
  updateFilters({ weekStart: (event.target as HTMLInputElement).value })
}

function changeStore(event: Event) {
  updateFilters({ storeId: (event.target as HTMLSelectElement).value })
}

function moveWeek(days: number) {
  if (!report.value) return
  // 营业日是日历日期，使用 UTC 运算避免浏览器时区与夏令时影响翻周。
  const monday = new Date(report.value.weekStart + 'T00:00:00Z')
  monday.setUTCDate(monday.getUTCDate() + days)
  updateFilters({ weekStart: monday.toISOString().slice(0, 10) })
}

async function load() {
  activeRequest?.abort()
  const request = new AbortController()
  activeRequest = request
  loading.value = true
  error.value = ''
  exportError.value = ''
  try {
    const result = await api.weeklyReport(filters.value, request.signal)
    if (!request.signal.aborted) report.value = result
  } catch (cause) {
    if (!request.signal.aborted) error.value = messageFor(cause)
  } finally {
    if (activeRequest === request) {
      activeRequest = undefined
      loading.value = false
    }
  }
}

async function exportReport(format: 'csv' | 'xlsx') {
  if (!report.value || loading.value || error.value || activeExport) return
  const request = new AbortController()
  activeExport = request
  exporting.value = true
  exportError.value = ''
  // 固定已显示的周一，避免默认周在切换营业日时与屏幕上的周报不同。
  const weekStart = report.value.weekStart
  try {
    const file = await api.downloadWeeklyReport({ ...filters.value, weekStart }, format, request.signal)
    if (request.signal.aborted) return
    const url = URL.createObjectURL(file)
    const link = document.createElement('a')
    link.href = url
    link.download = `weekly-report-${weekStart}.${format}`
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 0)
  } catch (cause) {
    if (!request.signal.aborted) exportError.value = messageFor(cause)
  } finally {
    activeExport = undefined
    exporting.value = false
  }
}

watch(filters, () => { if (route.name === 'weekly-report') void load() }, { immediate: true })
onUnmounted(() => {
  activeRequest?.abort()
  activeExport?.abort()
})
</script>

<template>
  <div class="weekly-report" :aria-busy="loading">
    <header class="page-heading report-heading">
      <div>
        <p class="eyebrow">{{ role === 'HQ' ? '总部工作台' : report?.stores[0]?.name || '门店工作台' }}</p>
        <h1>门店周报</h1>
        <p v-if="report && !loading && !error">{{ report.weekStart }} 至 {{ report.weekEnd }}</p>
      </div>
      <div class="report-controls">
        <div v-if="role === 'HQ'" class="report-field">
          <label for="report-store">门店</label>
          <select id="report-store" :value="filters.storeId" @change="changeStore">
            <option value="">全部门店</option>
            <option v-for="store in report?.stores" :key="store.id" :value="store.id">{{ store.name }}</option>
          </select>
        </div>
        <div class="report-field">
          <label for="report-week">周内日期</label>
          <input id="report-week" type="date" :value="filters.weekStart || report?.weekStart || ''" @change="changeDate">
        </div>
        <nav class="week-navigation" aria-label="切换周报">
          <button class="btn" type="button" :disabled="loading || !!error || !report" @click="moveWeek(-7)">上一周</button>
          <button class="btn" type="button" :disabled="!filters.weekStart" @click="updateFilters({ weekStart: '' })">本周</button>
          <button class="btn" type="button" :disabled="loading || !!error || !report" @click="moveWeek(7)">下一周</button>
        </nav>
        <div class="report-exports" role="group" aria-label="下载周报">
          <button class="btn" type="button" :disabled="loading || !!error || !report || exporting" @click="exportReport('csv')">导出 CSV</button>
          <button class="btn" type="button" :disabled="loading || !!error || !report || exporting" @click="exportReport('xlsx')">导出 Excel</button>
        </div>
      </div>
    </header>

    <p v-if="exportError" class="notice error" role="alert">{{ exportError }}</p>
    <div v-if="error" class="surface empty">
      <p class="notice error" role="alert">{{ error }}</p>
      <button class="btn" type="button" @click="load">重试</button>
    </div>
    <p v-else-if="loading" class="surface empty" role="status">正在读取门店周报…</p>

    <template v-else-if="report">
      <section aria-labelledby="weekly-summary">
        <h2 id="weekly-summary">周报概况</h2>
        <dl class="summary-grid">
          <div class="surface metric metric-rate">
            <dt>完成率</dt>
            <dd>{{ completion.rate }}</dd>
            <small>已提交 {{ completion.submitted }} / {{ completion.counted }}</small>
          </div>
          <div class="surface metric">
            <dt>漏检</dt>
            <dd :class="{ missed: report.summary.missedCount }">{{ report.summary.missedCount }}</dd>
          </div>
          <div class="surface metric">
            <dt>迟交</dt>
            <dd>{{ report.summary.lateCount }}</dd>
          </div>
          <div class="surface metric">
            <dt>未到期</dt>
            <dd>{{ report.summary.pendingCount }}</dd>
          </div>
          <div class="surface metric">
            <dt>检查异常</dt>
            <dd>{{ report.summary.issueCount }}</dd>
            <small>当前未结 {{ report.summary.openIssueCount }}</small>
          </div>
          <div class="surface metric">
            <dt>随手报</dt>
            <dd>{{ report.summary.adHocIssueCount }}</dd>
            <small>当前未结 {{ report.summary.openAdHocIssueCount }}</small>
          </div>
        </dl>
        <p class="hint">周报按已派发的检查统计完成情况。完成率按已提交和已到期未交的检查计算。</p>
      </section>

      <section v-if="role === 'HQ'" aria-labelledby="weekly-stores">
        <h2 id="weekly-stores">门店对比</h2>
        <p v-if="!report.byStore.length" class="surface empty">暂无可查看的门店。</p>
        <div v-else class="surface table-scroll" role="region" aria-labelledby="weekly-stores" tabindex="0">
          <table>
            <thead>
              <tr><th scope="col">门店</th><th v-for="column in columns" :key="column.key" scope="col">{{ column.label }}</th></tr>
            </thead>
            <tbody>
              <tr v-for="store in report.byStore" :key="store.storeId">
                <th scope="row">
                  <button v-if="store.storeId !== filters.storeId" class="store-link" type="button"
                    @click="updateFilters({ storeId: store.storeId })">{{ store.storeName }}</button>
                  <template v-else>{{ store.storeName }}</template>
                </th>
                <td v-for="column in columns" :key="column.key">{{ store.stats[column.key] }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section aria-labelledby="weekly-daily">
        <h2 id="weekly-daily">按日明细</h2>
        <div class="surface table-scroll" role="region" aria-labelledby="weekly-daily" tabindex="0">
          <table>
            <thead>
              <tr><th scope="col">营业日</th><th v-for="column in columns" :key="column.key" scope="col">{{ column.label }}</th></tr>
            </thead>
            <tbody>
              <tr v-for="day in report.daily" :key="day.date">
                <th scope="row"><time :datetime="day.date">{{ day.date }}</time></th>
                <td v-for="column in columns" :key="column.key">{{ day.stats[column.key] }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section aria-labelledby="weekly-recurring">
        <h2 id="weekly-recurring">重复异常</h2>
        <p v-if="!report.recurring.length" class="surface empty">所选周暂无重复异常。</p>
        <ul v-else class="surface recurring-list">
          <li v-for="issue in report.recurring" :key="issue.latestIssueId">
            <div>
              <h3>{{ issue.title }}</h3>
              <p>{{ issue.area }} · {{ issue.occurrences }} 次 · 涉及 {{ issue.affectedStores }} 家店 · 当前未结 {{ issue.openCount }}</p>
            </div>
            <RouterLink class="btn"
              :to="{ path: '/issues/' + encodeURIComponent(issue.latestIssueId), query: { ...route.query, from: 'weekly-report' } }"
              :aria-label="'查看最近异常 ' + issue.title"
            >查看最近异常</RouterLink>
          </li>
        </ul>
      </section>
    </template>
  </div>
</template>

<style scoped>
.weekly-report { display: grid; grid-template-columns: minmax(0, 1fr); gap: 18px; }
.report-heading, .report-controls, .week-navigation, .report-exports, .recurring-list li {
  display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px;
}
.report-heading, .recurring-list li { justify-content: space-between; }
.report-heading { margin: 0; }
.report-controls { align-items: end; }
.report-field { display: grid; gap: 3px; min-width: 0; }
.report-field label, .hint, .recurring-list p { color: var(--ink-secondary); }
h2 { margin: 0 0 8px; font-size: 1.05rem; }
h3, .recurring-list p { margin: 0; }
h3 { font-size: 1rem; overflow-wrap: anywhere; }
.summary-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 140px), 1fr));
  gap: 10px;
  margin: 0;
}
.metric { padding: 12px 14px; }
.metric-rate { background: var(--brand-soft); }
.metric dt, .metric small { color: var(--ink-secondary); }
.metric dd { margin: 2px 0; font: 700 1.6rem/1.25 var(--font-mono); }
.missed { color: var(--status-danger-fg); }
.hint { margin: 6px 0 0; }
.table-scroll { overflow-x: auto; }
table { width: 100%; min-width: 520px; border-collapse: collapse; }
th, td { padding: 8px 12px; border-bottom: 1px solid var(--border-subtle); text-align: right; }
th:first-child { text-align: left; overflow-wrap: anywhere; min-width: 110px; }
thead th { background: var(--bg-subtle); font-size: 13px; font-weight: 650; }
td { font-variant-numeric: tabular-nums; }
tr:last-child td, tbody tr:last-child th { border-bottom: 0; }
.store-link {
  border: 0; background: transparent; color: var(--brand); min-height: 28px; padding: 0; font-weight: 650; cursor: pointer; text-align: left;
}
.store-link:hover { text-decoration: underline; }
.recurring-list { padding: 0 14px; margin: 0; list-style: none; }
.recurring-list li { padding-block: 12px; border-bottom: 1px solid var(--border-subtle); }
.recurring-list li:last-child { border-bottom: 0; }
.empty { margin: 0; }
</style>
