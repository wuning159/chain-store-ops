<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import type { Account, InspectionSummary, IssueSummary, Workspace } from '../api'
import SpotInspectionStart from '../components/SpotInspectionStart.vue'
import { formatDateTime, INSPECTION_REFRESH_MS, inspectionStatus, inspectionTypeName, inspectionWindow, ISSUE_SOURCE_NAMES, issueStatus } from '../presentation'

const props = defineProps<{
  account: Account
  workspace: Workspace | null
  loading: boolean
  error: string
  businessDate: string
}>()

const emit = defineEmits<{
  'date-change': [date: string]
  refresh: []
  'refresh-routine': []
}>()

type BoardFilter = 'all' | 'unsubmitted' | 'open' | 'review'

const boardFilter = ref<BoardFilter>('all')
const storeId = ref('')
const isHq = computed(() => props.account.role === 'HQ')
const isSupervisor = computed(() => props.account.role === 'SUPERVISOR')
const multiStore = computed(() => isHq.value || isSupervisor.value)
const isManager = computed(() => props.account.role === 'MANAGER')
const inspections = computed(() => props.workspace?.inspections ?? [])
const issues = computed(() => props.workspace?.issues ?? [])
const stores = computed(() => props.workspace?.stores ?? [])
const singleStoreName = computed(() => stores.value.length === 1 ? stores.value[0]?.name : '')
let refreshTimer: number | undefined

onMounted(() => {
  refreshTimer = window.setInterval(() => {
    if (document.visibilityState === 'visible' && inspections.value.some((item) =>
      item.inspectionType === 'ROUTINE' && (item.status === 'UPCOMING' || item.status === 'PENDING')
    )) emit('refresh-routine')
  }, INSPECTION_REFRESH_MS)
})

onUnmounted(() => window.clearInterval(refreshTimer))

watch(() => props.workspace, (workspace) => {
  if (workspace && !workspace.stores.some((store) => store.id === storeId.value)) storeId.value = ''
})

const storeRows = computed(() => stores.value.map((store) => ({
  ...store,
  inspections: inspections.value.filter((item) => item.storeId === store.id),
  issues: issues.value.filter((item) => item.storeId === store.id),
})))

const scopedRows = computed(() => storeRows.value.filter((store) => !storeId.value || store.id === storeId.value))
const scopedInspections = computed(() => scopedRows.value.flatMap((store) => store.inspections))
const scopedIssues = computed(() => scopedRows.value.flatMap((store) => store.issues))

function isFollowingUp(issue: IssueSummary) {
  return issue.status === 'AWAITING_ACCEPTANCE' || issue.status === 'IN_PROGRESS'
}

const metrics = computed(() => {
  const submitted = scopedInspections.value.filter((item) => item.status === 'SUBMITTED').length
  const overdue = scopedInspections.value.filter((item) => item.status === 'OVERDUE').length

  return [
    { id: 'all', title: '门店', count: scopedRows.value.length, caption: `应做 ${scopedInspections.value.length} 项 · 已交 ${submitted} 项` },
    { id: 'unsubmitted', title: '未提交检查', count: scopedInspections.value.length - submitted, caption: `其中逾期 ${overdue} 项` },
    { id: 'open', title: '异常跟进中', count: scopedIssues.value.filter(isFollowingUp).length, caption: '待接手、处理中或待补改' },
    { id: 'review', title: '待店长复核', count: scopedIssues.value.filter((issue) => issue.status === 'AWAITING_REVIEW').length, caption: '已提交整改' },
  ] as const
})

const visibleRows = computed(() => scopedRows.value.filter((store) => {
  switch (boardFilter.value) {
    case 'unsubmitted': return store.inspections.some((item) => item.status !== 'SUBMITTED')
    case 'open': return store.issues.some(isFollowingUp)
    case 'review': return store.issues.some((issue) => issue.status === 'AWAITING_REVIEW')
    default: return true
  }
}))

function issueAction(issue: IssueSummary) {
  const actions = issue.allowedActions
  if (actions.includes('REVIEW')) return '打开对比照片并复核'
  if (actions.includes('ACCEPT')) return '查看交接并接手'
  if (actions.includes('SUBMIT_FIX')) return issue.reworkRequired ? '查看退回原因并补改' : '处理异常'
  if (actions.includes('HANDOVER')) return '发起交接'
  return ''
}

function inspectionAction(item: InspectionSummary) {
  return item.allowedActions.includes('SUBMIT') ? `开始${inspectionTypeName(item.inspectionType)}` : '查看检查单'
}

function issueTone(issue: IssueSummary) {
  if (issue.status === 'CLOSED') return 'ok'
  if (issue.status === 'AWAITING_REVIEW') return 'review'
  return issue.reworkRequired ? 'danger' : 'warn'
}

function inspectionTone(item: InspectionSummary) {
  if (item.status === 'SUBMITTED') return 'ok'
  if (item.status === 'UPCOMING') return 'neutral'
  return item.status === 'OVERDUE' ? 'danger' : 'warn'
}

const actionableIssues = computed(() => issues.value.filter(issueAction))
const openIssues = computed(() => issues.value.filter((issue) => issue.status !== 'CLOSED'))
const mobileSections = computed(() => [
  { title: isManager.value ? '需我复核' : '需要我处理', emptyText: '暂无待办异常', issues: actionableIssues.value },
  { title: isManager.value ? '检查任务' : '本班检查任务', emptyText: '暂无检查任务', inspections: inspections.value },
  { title: isManager.value ? '门店跟进中' : '异常进展', emptyText: '暂无跟进中的异常', issues: openIssues.value.filter((issue) => !issueAction(issue)) },
  { title: '已关闭异常', emptyText: '暂无已关闭异常', issues: issues.value.filter((issue) => issue.status === 'CLOSED') },
])

function changeDate(event: Event) {
  emit('date-change', (event.target as HTMLInputElement).value)
}
</script>

<template>
  <section class="workspace" :aria-label="isHq ? '总部运营看板' : isSupervisor ? '区域督导工作台' : '门店工作台'">
    <header class="page-heading workspace-heading" :class="{ 'mobile-heading': !multiStore }">
      <div>
        <p v-if="!isSupervisor" class="eyebrow">{{ isHq ? '总部工作台' : singleStoreName || '门店工作台' }}</p>
        <h1>{{ isHq ? '连锁门店每日运营看板' : isSupervisor ? '区域督导工作台' : isManager ? (businessDate ? '本店检查' : '本店今日') : '本班待办' }}</h1>
        <p v-if="!multiStore" class="muted workspace-subtitle">
          {{ account.displayName }}<template v-if="workspace"> · 营业日 {{ workspace.businessDate }}</template>
        </p>
      </div>
      <RouterLink v-if="!multiStore" class="btn primary" to="/issues/report">随手报异常</RouterLink>
      <SpotInspectionStart v-if="isSupervisor" :account-id="account.id" :stores="stores" :selected-store-id="storeId"
        @started="emit('refresh')" />
      <div v-if="multiStore || isManager" class="workspace-filters">
        <label class="workspace-filter">
          <span>营业日</span>
          <input type="date" :value="businessDate || workspace?.businessDate || ''" @change="changeDate" />
        </label>
        <label v-if="multiStore" class="workspace-filter">
          <span>门店</span>
          <select v-model="storeId">
            <option value="">{{ isHq ? '全部门店' : '本片区门店' }}</option>
            <option v-for="store in stores" :key="store.id" :value="store.id">{{ store.name }}</option>
          </select>
        </label>
        <button v-if="businessDate" type="button" class="btn" @click="emit('date-change', '')">回到当前营业日</button>
      </div>
    </header>

    <div v-if="error" class="notice error workspace-error" role="alert">
      <span>{{ error }}</span>
      <button type="button" class="btn" :disabled="loading" @click="emit('refresh')">重试</button>
    </div>
    <p v-if="loading" class="surface empty" role="status">正在加载工作台…</p>

    <template v-else-if="workspace">
      <template v-if="multiStore">
        <div class="workspace-metrics" role="group" aria-label="按门店状态筛选">
          <button
            v-for="metric in metrics"
            :key="metric.id"
            type="button"
            class="surface workspace-metric"
            :aria-pressed="boardFilter === metric.id"
            @click="boardFilter = metric.id"
          >
            <span class="metric-title">{{ metric.title }}</span>
            <strong class="metric-number">{{ metric.count }}</strong>
            <span class="muted metric-caption">{{ metric.caption }}</span>
          </button>
        </div>

        <section class="surface table-card" aria-labelledby="workspace-table-title">
          <header class="table-heading">
            <h2 id="workspace-table-title">门店检查与异常追踪</h2>
            <span class="muted table-range">营业日 {{ workspace.businessDate }} · {{ visibleRows.length }} 家门店</span>
          </header>
          <div v-if="visibleRows.length" class="table-scroll" tabindex="0" role="region" aria-labelledby="workspace-table-title">
            <table class="workspace-table" aria-labelledby="workspace-table-title">
              <thead>
                <tr>
                  <th scope="col">门店</th>
                  <th scope="col">检查任务</th>
                  <th scope="col">异常闭环</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="store in visibleRows" :key="store.id">
                  <th scope="row">{{ store.name }}</th>
                  <td>
                    <ul v-if="store.inspections.length" class="table-items">
                      <li v-for="item in store.inspections" :key="item.id" class="record-line">
                        <div class="record-info">
                          <RouterLink class="record-title" :to="`/inspections/${encodeURIComponent(item.id)}`">{{ item.title }}</RouterLink>
                          <span class="muted">{{ inspectionTypeName(item.inspectionType) }}<template v-if="item.roundName"> · {{ item.roundName }}</template> · {{ item.shiftName }}</span>
                          <span v-if="item.availableAt" class="muted">{{ inspectionWindow(item) }}</span>
                          <span v-if="item.submittedAt || !item.availableAt" class="muted">{{ item.submittedAt ? `提交于 ${formatDateTime(item.submittedAt, item.storeZoneId)}` : `截止 ${formatDateTime(item.dueAt, item.storeZoneId)}` }}</span>
                        </div>
                        <span class="badge workspace-badge" :data-tone="inspectionTone(item)">{{ inspectionStatus(item.status) }}</span>
                      </li>
                    </ul>
                    <span v-else class="muted">暂无检查任务</span>
                  </td>
                  <td>
                    <ul v-if="store.issues.length" class="table-items">
                      <li v-for="issue in store.issues" :key="issue.id" class="record-line">
                        <div class="record-info">
                          <RouterLink class="record-title" :to="`/issues/${encodeURIComponent(issue.id)}`">
                            <span class="record-code">{{ issue.code }}</span> {{ issue.title }}
                          </RouterLink>
                          <span class="muted">{{ ISSUE_SOURCE_NAMES[issue.source] }} · {{ issue.assignee?.displayName || '未分配' }} · 原营业日 {{ issue.businessDate }}</span>
                        </div>
                        <span class="badge workspace-badge" :data-tone="issueTone(issue)">{{ issueStatus(issue) }}</span>
                      </li>
                    </ul>
                    <span v-else class="muted">暂无异常</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="empty">当前筛选条件下暂无门店</p>
        </section>
      </template>

      <template v-else>
        <div class="surface mobile-summary">
          <div><span>检查已交</span><strong>{{ inspections.filter((item) => item.status === 'SUBMITTED').length }} / {{ inspections.length }}</strong></div>
          <div><span>未结异常</span><strong>{{ openIssues.length }} 单</strong></div>
        </div>

        <section v-for="group in mobileSections" :key="group.title" class="mobile-section" :aria-label="group.title">
          <header class="mobile-section-heading">
            <h2>{{ group.title }}</h2>
            <span class="muted">{{ group.issues?.length ?? group.inspections?.length ?? 0 }} {{ group.inspections ? '项' : '单' }}</span>
          </header>
          <template v-if="group.issues?.length">
            <article v-for="issue in group.issues" :key="issue.id" class="surface mobile-record" :data-tone="issueTone(issue)">
              <div class="mobile-record-head">
                <span class="record-code">{{ issue.code }}</span>
                <span class="badge workspace-badge" :data-tone="issueTone(issue)">{{ issueStatus(issue) }}</span>
              </div>
              <h3>{{ issue.title }}</h3>
              <div class="muted mobile-meta">
                <span v-if="!singleStoreName">{{ issue.storeName }}</span>
                <span>{{ ISSUE_SOURCE_NAMES[issue.source] }}</span>
                <span>负责人 {{ issue.assignee?.displayName || '未分配' }}</span>
                <span>原营业日 {{ issue.businessDate }}</span>
              </div>
              <RouterLink :to="`/issues/${encodeURIComponent(issue.id)}`" class="btn mobile-action" :class="{ primary: issueAction(issue) }">
                {{ issueAction(issue) || (issue.allowedActions.includes('REASSIGN') ? '查看并转派' : issue.status === 'CLOSED' ? '回看完整记录' : '查看异常详情') }}
              </RouterLink>
            </article>
          </template>
          <template v-else-if="group.inspections?.length">
            <article v-for="item in group.inspections" :key="item.id" class="surface mobile-record" :data-tone="inspectionTone(item)">
              <div class="mobile-record-head">
                <h3>{{ item.title }}</h3>
                <span class="badge workspace-badge" :data-tone="inspectionTone(item)">{{ inspectionStatus(item.status) }}</span>
              </div>
              <div class="muted mobile-meta">
                <span v-if="!singleStoreName">{{ item.storeName }}</span>
                <span>{{ inspectionTypeName(item.inspectionType) }}<template v-if="item.roundName"> · {{ item.roundName }}</template> · {{ item.shiftName }}</span>
                <span v-if="item.availableAt">{{ inspectionWindow(item) }}</span>
                <span v-if="item.submittedAt || !item.availableAt">{{ item.submittedAt ? `提交于 ${formatDateTime(item.submittedAt, item.storeZoneId)}` : `截止 ${formatDateTime(item.dueAt, item.storeZoneId)}` }}</span>
              </div>
              <RouterLink :to="`/inspections/${encodeURIComponent(item.id)}`" class="btn mobile-action" :class="{ primary: item.allowedActions.includes('SUBMIT') }">
                {{ inspectionAction(item) }}
              </RouterLink>
            </article>
          </template>
          <p v-else class="surface empty">{{ group.emptyText }}</p>
        </section>
      </template>
    </template>
  </section>
</template>

<style scoped>
.workspace { display: grid; gap: 16px; }
.workspace-heading { display: flex; flex-wrap: wrap; align-items: end; justify-content: space-between; gap: 12px; margin-bottom: 0; }
.workspace-subtitle { margin: 4px 0 0; }
.workspace-filters { display: flex; flex-wrap: wrap; align-items: end; gap: 10px; }
.workspace-filter { display: grid; gap: 4px; min-width: 124px; font-size: .82rem; color: var(--ink-secondary); }
.workspace-filter input, .workspace-filter select {
  min-height: 40px;
  padding: 6px 10px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--ink-primary);
}
.workspace-error { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 12px; }
.workspace-metrics { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.workspace-metric {
  display: grid;
  gap: 6px;
  padding: 14px 16px;
  text-align: start;
  cursor: pointer;
  color: var(--ink-primary);
}
.workspace-metric:hover { border-color: var(--brand); }
.workspace-metric[aria-pressed='true'] { border-color: var(--brand); background: var(--brand-soft); }
.metric-title { font-weight: 650; }
.metric-number { font: 700 1.9rem/1.15 var(--font-mono); }
.metric-caption { font-size: .82rem; }
.table-card { padding: 0; min-width: 0; overflow: hidden; }
.table-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 16px;
  padding: 15px 18px;
}
.table-heading h2, .mobile-section-heading h2 { margin: 0; font-size: 1rem; }
.table-range, .record-info > .muted { font-size: .82rem; }
.table-scroll { overflow-x: auto; }
.table-scroll:focus-visible { outline-offset: -2px; }
.workspace-table { min-width: 680px; width: 100%; border-collapse: collapse; table-layout: fixed; text-align: start; }
.workspace-table thead { background: var(--bg-subtle); color: var(--ink-secondary); }
.workspace-table th, .workspace-table td { padding: 12px 16px; border-top: 1px solid var(--border-subtle); text-align: start; vertical-align: top; }
.workspace-table th:first-child { width: 18%; }
.table-items { list-style: none; margin: 0; padding: 0; }
.record-line { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; }
.record-line + .record-line { border-top: 1px solid var(--border-subtle); margin-top: 9px; padding-top: 9px; }
.record-info { display: grid; gap: 4px; min-width: 0; }
.record-title { color: var(--brand); font-weight: 650; text-decoration: none; overflow-wrap: anywhere; }
.record-title:hover { text-decoration: underline; }
.record-code { font-family: var(--font-mono); font-weight: 650; }
.workspace-badge { flex-shrink: 0; white-space: nowrap; }
.workspace-badge[data-tone='ok'] { color: var(--status-ok-fg); background: var(--status-ok-bg); border-color: var(--status-ok-bd); }
.workspace-badge[data-tone='warn'] { color: var(--status-warn-fg); background: var(--status-warn-bg); border-color: var(--status-warn-bd); }
.workspace-badge[data-tone='danger'] { color: var(--status-danger-fg); background: var(--status-danger-bg); border-color: var(--status-danger-bd); }
.workspace-badge[data-tone='review'] { color: var(--status-review-fg); background: var(--status-review-bg); border-color: var(--status-review-bd); }
.muted { color: var(--ink-secondary); }
.mobile-heading { border-bottom: 1px solid var(--border-subtle); padding-bottom: 12px; }
.mobile-summary { display: grid; grid-template-columns: 1fr 1fr; padding: 0; }
.mobile-summary > div { display: grid; gap: 2px; padding: 11px 14px; }
.mobile-summary > div + div { border-left: 1px solid var(--border-subtle); }
.mobile-summary span, .mobile-meta, .mobile-section-heading span { color: var(--ink-secondary); font-size: .85rem; }
.mobile-summary strong { font-variant-numeric: tabular-nums; }
.mobile-section { display: grid; gap: 8px; }
.mobile-section-heading, .mobile-record-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; }
.mobile-record { display: grid; gap: 8px; padding: 12px; border-left-width: 4px; }
.mobile-record[data-tone='ok'] { border-left-color: var(--status-ok-bd); }
.mobile-record[data-tone='warn'] { border-left-color: var(--status-warn-bd); }
.mobile-record[data-tone='danger'] { border-left-color: var(--status-danger-bd); }
.mobile-record[data-tone='review'] { border-left-color: var(--status-review-bd); }
.mobile-record h3 { margin: 0; font-size: 1rem; overflow-wrap: anywhere; }
.mobile-meta { display: flex; flex-wrap: wrap; gap: 3px 10px; }
.mobile-action { display: flex; justify-content: center; min-height: 44px; margin-top: 3px; }

@media (max-width: 760px) {
  .workspace-heading { align-items: start; }
  .workspace-filters { justify-content: start; }
  .workspace-metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
}
</style>
