<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { api, ISSUE_PRINT_REPORT_LIMIT, messageFor, type IssuePrintReport } from '../api'
import ReportEvidencePhoto from '../components/ReportEvidencePhoto.vue'
import { formatDateTime, inspectionRange, ISSUE_EVENT_NAMES, ISSUE_SEVERITY_NAMES, ISSUE_SOURCE_NAMES, issueStatus } from '../presentation'

const route = useRoute()
const report = ref<IssuePrintReport>()
const error = ref('')
const loading = ref(false)
const photoStates = ref(new Map<string, boolean>())
let activeRequest: AbortController | undefined

const issueIds = computed(() => [route.query.ids].flat().filter((id): id is string => typeof id === 'string' && id.length > 0))
const back = computed(() => {
  const { ids, returnIssue, ...query } = route.query
  if (typeof returnIssue === 'string' && issueIds.value.length === 1 && issueIds.value[0] === returnIssue) {
    return { to: { path: `/issues/${encodeURIComponent(returnIssue)}`, query }, label: '返回异常单' }
  }
  return { to: { name: 'issue-archive', query }, label: '返回异常档案' }
})

const sheets = computed(() => report.value?.issues.map(issue => ({
  issue, attempts: [...issue.attempts].sort((a, b) => a.sequence - b.sequence),
})) ?? [])
const photoKeys = computed(() => sheets.value.flatMap(({ issue, attempts }) => [
  ...(issue.found.attachmentId ? [`found:${issue.id}`] : []),
  ...attempts.filter(attempt => attempt.attachmentId).map(attempt => `attempt:${issue.id}:${attempt.id}`),
]))
const readyPhotos = computed(() => photoKeys.value.filter(key => photoStates.value.get(key) === true).length)
const failedPhotos = computed(() => photoKeys.value.some(key => photoStates.value.get(key) === false))
const canPrint = computed(() => !loading.value && sheets.value.length > 0 && readyPhotos.value === photoKeys.value.length)

async function load() {
  activeRequest?.abort()
  const request = new AbortController()
  activeRequest = request
  error.value = ''
  report.value = undefined
  photoStates.value = new Map()
  loading.value = true
  try {
    const ids = issueIds.value
    if (!ids.length || ids.length > ISSUE_PRINT_REPORT_LIMIT || new Set(ids).size !== ids.length) {
      error.value = `请选择 1 至 ${ISSUE_PRINT_REPORT_LIMIT} 张不同的异常单。`
      return
    }
    const result = await api.issuePrintReport(ids, request.signal)
    if (!request.signal.aborted) {
      if (result.issues.length === ids.length) report.value = result
      else error.value = '未能读取全部异常单，请重新读取报告。'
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

function printReport() {
  if (canPrint.value) window.print()
}

watch(() => route.query.ids, () => { if (route.name === 'issue-print-report') void load() }, { immediate: true })
onUnmounted(() => activeRequest?.abort())
</script>

<template>
  <div class="print-report">
    <header class="page-heading report-controls">
      <div>
        <RouterLink class="btn" :to="back.to">← {{ back.label }}</RouterLink>
        <h1>异常整改报告</h1>
      </div>
      <button class="btn primary" type="button" :disabled="!canPrint" @click="printReport">打印／另存 PDF</button>
    </header>

    <div v-if="error || failedPhotos" class="notice error report-status" role="alert">
      <p>{{ error || '有已登记的照片无法读取，报告暂不可打印。' }}</p>
      <button class="btn" type="button" @click="load">重新读取报告</button>
    </div>
    <p v-else-if="loading || !canPrint" class="notice report-status" role="status">
      {{ loading ? '正在读取整改报告…' : `正在加载报告照片（${readyPhotos} / ${photoKeys.length}）…` }}
    </p>
    <p v-if="!canPrint" class="print-blocked">报告暂不可打印。请返回页面，确认报告及全部照片加载成功后重试。</p>

    <div v-if="report" class="report-sheets" :class="{ 'report-incomplete': !canPrint }">
      <article v-for="({ issue, attempts }, index) in sheets" :key="issue.id" class="surface report-sheet" :aria-labelledby="`report-issue-${index}`">
        <header class="sheet-heading">
          <p>巡班 · 异常整改报告</p>
          <h2 :id="`report-issue-${index}`">{{ issue.code }} · {{ issue.title }}</h2>
          <p>生成时间 {{ formatDateTime(report.asOf, issue.storeZoneId) }}</p>
        </header>
        <dl class="report-facts">
          <div><dt>门店</dt><dd>{{ issue.storeName }}</dd></div>
          <div><dt>原营业日</dt><dd>{{ issue.businessDate }}</dd></div>
          <div><dt>发现区域</dt><dd>{{ issue.area || '—' }}</dd></div>
          <div><dt>来源</dt><dd>{{ ISSUE_SOURCE_NAMES[issue.source] }}<template v-if="issue.inspection"> · {{ issue.inspection.itemTitle }}</template></dd></div>
          <div><dt>状态</dt><dd>{{ issueStatus(issue) }}</dd></div>
          <div><dt>异常等级</dt><dd>{{ ISSUE_SEVERITY_NAMES[issue.severity ?? 'NORMAL'] }}</dd></div>
          <div><dt>当前负责人</dt><dd>{{ issue.assignee?.displayName ?? '—' }}</dd></div>
          <div><dt>原处理截止</dt><dd>{{ formatDateTime(issue.dueAt, issue.storeZoneId) }}</dd></div>
          <template v-if="issue.inspection?.reading != null">
            <div><dt>原读数</dt><dd>{{ issue.inspection.reading }} {{ issue.inspection.unit }}</dd></div>
            <div><dt>合格范围</dt><dd>{{ inspectionRange(issue.inspection) }}</dd></div>
          </template>
        </dl>

        <section class="report-section">
          <h3>发现记录</h3>
          <p>{{ issue.found.by.displayName }} · <time :datetime="issue.found.at">{{ formatDateTime(issue.found.at, issue.storeZoneId) }}</time></p>
          <p class="report-note">{{ issue.found.note }}</p>
          <ReportEvidencePhoto :attachment-id="issue.found.attachmentId" label="发现照"
            @settled="photoStates.set(`found:${issue.id}`, $event)" />
        </section>

        <section class="report-section">
          <h3>历轮整改与复核</h3>
          <p v-if="!attempts.length">暂无整改记录。</p>
          <section v-for="attempt in attempts" :key="attempt.id" class="report-entry">
            <h4>第 {{ attempt.sequence }} 轮整改</h4>
            <p>{{ attempt.submittedBy.displayName }} · <time :datetime="attempt.submittedAt">{{ formatDateTime(attempt.submittedAt, issue.storeZoneId) }}</time></p>
            <p class="report-note">{{ attempt.note }}</p>
            <ReportEvidencePhoto :attachment-id="attempt.attachmentId" :label="`第 ${attempt.sequence} 轮整改照`"
              @settled="photoStates.set(`attempt:${issue.id}:${attempt.id}`, $event)" />
            <div class="report-review">
              <p v-if="!attempt.review">复核结果：待复核</p>
              <template v-else>
                <p>复核结果：{{ attempt.review.decision === 'APPROVE' ? '通过' : '退回补改' }} · {{ attempt.review.reviewedBy.displayName }} ·
                  <time :datetime="attempt.review.reviewedAt">{{ formatDateTime(attempt.review.reviewedAt, issue.storeZoneId) }}</time>
                </p>
                <p v-if="attempt.review.reason" class="report-note">{{ attempt.review.decision === 'RETURN' ? '退回原因' : '通过备注' }} {{ attempt.review.reason }}</p>
              </template>
            </div>
          </section>
        </section>

        <section class="report-section">
          <h3>流转时间线</h3>
          <ol v-if="issue.timeline.length" class="report-timeline">
            <li v-for="(entry, sequence) in issue.timeline" :key="sequence">
              <strong>{{ ISSUE_EVENT_NAMES[entry.type] }}</strong> · {{ entry.by.displayName }} ·
              <time :datetime="entry.at">{{ formatDateTime(entry.at, issue.storeZoneId) }}</time>
              <p v-if="entry.note" class="report-note">{{ entry.note }}</p>
            </li>
          </ol>
          <p v-else>暂无流转记录。</p>
        </section>
      </article>
    </div>
  </div>
</template>

<style scoped>
.report-controls { display: flex; flex-wrap: wrap; align-items: end; justify-content: space-between; gap: 8px; }
.report-status p { margin: 0 0 8px; }
.report-sheets { display: grid; gap: 14px; }
.report-sheet { padding: clamp(14px, 3vw, 28px); overflow-wrap: anywhere; }
.sheet-heading { border-bottom: 1px solid var(--border-strong); padding-bottom: 10px; }
.sheet-heading h2 { margin: 3px 0; font-size: 1.35rem; }
.sheet-heading p { margin: 0; color: var(--ink-secondary); }
.report-facts { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 148px), 1fr)); gap: 8px; }
.report-facts dt { color: var(--ink-secondary); }
.report-facts dd { font-weight: 650; margin: 0; }
.report-section { border-top: 1px solid var(--border-subtle); margin-top: 14px; padding-top: 10px; }
.report-section h3, .report-section h4 { margin: 0 0 4px; }
.report-section p { margin: 4px 0; }
.report-entry + .report-entry { border-top: 1px dashed var(--border-subtle); margin-top: 10px; padding-top: 10px; }
.report-note { white-space: pre-wrap; }
.report-timeline { padding-inline-start: 20px; margin: 4px 0 0; }
.report-timeline li + li { margin-top: 6px; }
.print-blocked { display: none; }

@page issue-report { size: A4; margin: 14mm; }
@media print {
  /* 浏览器的原生打印也必须等到全部证据照片加载成功。 */
  .print-report { page: issue-report; }
  .report-controls, .report-status { display: none; }
  .print-blocked { display: block; }
  .report-sheets { display: block; }
  .report-sheets.report-incomplete { display: none; }
  .report-sheet { padding: 0; border: 0; box-shadow: none; background: white; color: #161d26; }
  .report-sheet + .report-sheet { break-before: page; }
  .sheet-heading, .report-facts, .report-review, .report-timeline li { break-inside: avoid; }
  h2, h3, h4 { break-after: avoid; }
}
</style>
