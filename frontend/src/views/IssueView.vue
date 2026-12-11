<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { api, ApiError, messageFor, type IssueDetail, type ReassignmentTarget } from '../api'
import EvidencePhoto from '../components/EvidencePhoto.vue'
import EvidenceUpload from '../components/EvidenceUpload.vue'
import { formatDateTime, inspectionRange, ISSUE_EVENT_NAMES, ISSUE_SEVERITY_NAMES, issueStatus, overdueDuration } from '../presentation'

defineProps<{ canPrintReport: boolean }>()
const emit = defineEmits<{ changed: [] }>()
const route = useRoute()
const issueId = String(route.params.id)
const issueBack = computed(() => {
  const { archive, from, ...query } = route.query
  if (archive === 'true') return { to: { name: 'issue-archive', query: { ...query, from } }, label: '返回异常档案' }
  if (from === 'follow-up') return { to: { name: 'follow-up', query }, label: '返回异常跟进' }
  if (from === 'weekly-report') return { to: { name: 'weekly-report', query }, label: '返回门店周报' }
  if (from === 'notifications') return { to: { name: 'notifications', query }, label: '返回消息' }
  return { to: '/', label: '返回工作台' }
})
const issue = ref<IssueDetail>()
const loading = ref(true)
const loadError = ref('')
const actionError = ref('')
const dialogError = ref('')
const dialogStale = ref(false)
const saving = ref(false)
const uploading = ref(false)
const fixNote = ref('')
const fixPhoto = ref<string | null>(null)
const targetShiftId = ref('')
const handoverDone = ref('')
const handoverNext = ref('')
const approveNote = ref('')
const returnReason = ref('')
const reviewAttemptId = ref('')
const handoverDialog = ref<HTMLDialogElement>()
const returnDialog = ref<HTMLDialogElement>()
const reassignDialog = ref<HTMLDialogElement>()
const followUpDialog = ref<HTMLDialogElement>()
const followUpNote = ref('')
const reassignTarget = ref<ReassignmentTarget>()
const reassignNote = ref('')
const actionErrorPanel = ref<HTMLElement>()
const busy = computed(() => loading.value || saving.value || uploading.value)
const attempts = computed(() => [...(issue.value?.attempts ?? [])].sort((a, b) => b.sequence - a.sequence))
const latest = computed(() => attempts.value[0])
const mostRecentReturn = computed(() => attempts.value.find(attempt => attempt.review?.decision === 'RETURN')?.review)
const canHandover = computed(() => issue.value?.allowedActions.includes('HANDOVER'))
const canAccept = computed(() => issue.value?.allowedActions.includes('ACCEPT') && !!issue.value.handover)
const canFix = computed(() => issue.value?.allowedActions.includes('SUBMIT_FIX'))
const canReview = computed(() => issue.value?.allowedActions.includes('REVIEW') && !!latest.value && !latest.value.review)
const canReassign = computed(() => issue.value?.allowedActions.includes('REASSIGN') && !!issue.value.reassignmentTargets?.length)
const canFollowUp = computed(() => issue.value?.allowedActions.includes('FOLLOW_UP'))

async function load() {
  loading.value = true
  loadError.value = ''
  actionError.value = ''
  try {
    const previousAttemptId = latest.value?.id
    issue.value = await api.issue(issueId)
    if (latest.value?.id !== previousAttemptId) {
      fixNote.value = ''
      fixPhoto.value = null
      approveNote.value = ''
      returnReason.value = ''
    }
  } catch (error) {
    if (error instanceof ApiError && (error.status === 403 || error.status === 404)) {
      issue.value = undefined
      clearDrafts()
    }
    loadError.value = messageFor(error)
  } finally {
    loading.value = false
  }
}

function clearDrafts() {
  fixNote.value = ''
  fixPhoto.value = null
  targetShiftId.value = ''
  handoverDone.value = ''
  handoverNext.value = ''
  approveNote.value = ''
  returnReason.value = ''
}

async function showActionError(message: string) {
  actionError.value = message
  await nextTick()
  actionErrorPanel.value?.focus()
}

async function save(request: () => Promise<IssueDetail>, dialog?: HTMLDialogElement) {
  if (busy.value || (dialog?.open && dialogStale.value)) return
  saving.value = true
  actionError.value = ''
  dialogError.value = ''
  dialogStale.value = false
  try {
    issue.value = await request()
    dialog?.close()
    if (!dialog || dialog !== followUpDialog.value) clearDrafts()
    emit('changed')
    await load()
  } catch (error) {
    if (dialog?.open) {
      dialogError.value = messageFor(error)
      dialogStale.value = error instanceof ApiError && error.status === 409
    } else {
      await showActionError(messageFor(error))
    }
  } finally {
    saving.value = false
  }
}

function submitFix() {
  const note = fixNote.value.trim()
  const attachmentId = fixPhoto.value
  if (!note || !attachmentId) {
    void showActionError('请填写本轮整改说明并上传现场照片。')
    return
  }
  void save(() => api.submitFix(issueId, { note, attachmentId }))
}

function openHandover() {
  dialogError.value = ''
  dialogStale.value = false
  handoverDialog.value?.showModal()
}

function submitHandover() {
  const done = handoverDone.value.trim()
  const next = handoverNext.value.trim()
  if (!targetShiftId.value || !done || !next) {
    dialogError.value = '请选择接班班次，并填写已处理事项和下一步。'
    return
  }
  void save(() => api.handover(issueId, { targetShiftId: targetShiftId.value, done, next }), handoverDialog.value)
}

function acceptHandover() {
  const handoverId = issue.value?.handover?.id
  if (handoverId) void save(() => api.accept(issueId, handoverId))
}

function openReturn() {
  if (!latest.value) return
  dialogError.value = ''
  dialogStale.value = false
  // 打开对话框时绑定复核轮次，避免退回原因误用到下一轮。
  reviewAttemptId.value = latest.value.id
  returnDialog.value?.showModal()
}

function returnFix() {
  const reason = returnReason.value.trim()
  if (!reason) {
    dialogError.value = '请填写具体的退回原因。'
    return
  }
  void save(() => api.review(issueId, reviewAttemptId.value, { decision: 'RETURN', reason }), returnDialog.value)
}

function approveFix() {
  const attemptId = latest.value?.id
  if (!attemptId) return
  void save(() => api.review(issueId, attemptId, { decision: 'APPROVE', reason: approveNote.value.trim() || null }))
}

function openReassignment() {
  dialogError.value = ''
  dialogStale.value = false
  reassignTarget.value = undefined
  reassignNote.value = ''
  reassignDialog.value?.showModal()
}

function submitReassignment() {
  const target = reassignTarget.value
  const note = reassignNote.value.trim()
  if (!target || !note) {
    dialogError.value = '请选择接手店员并填写转派原因。'
    return
  }
  void save(() => api.reassign(issueId, { accountId: target.accountId, shiftId: target.shiftId, note }), reassignDialog.value)
}

function openFollowUp() {
  dialogError.value = ''
  dialogStale.value = false
  followUpNote.value = ''
  followUpDialog.value?.showModal()
}

function submitFollowUp() {
  const note = followUpNote.value.trim()
  if (!note) {
    dialogError.value = '请填写跟进备注。'
    return
  }
  void save(() => api.noteFollowUp(issueId, note), followUpDialog.value)
}

function preventCancelWhileSaving(event: Event) {
  if (saving.value) event.preventDefault()
}

onMounted(load)
</script>

<template>
  <div class="issue-view">
    <nav class="issue-heading" aria-label="异常详情导航">
      <RouterLink class="btn" :to="issueBack.to">← {{ issueBack.label }}</RouterLink>
      <RouterLink v-if="canPrintReport && issue && !loading" class="btn"
        :to="{ name: 'issue-print-report', query: { ...route.query, ids: [issue.id], returnIssue: issue.id } }">查看整改报告</RouterLink>
    </nav>

    <p v-if="loading && !issue" class="surface empty" role="status">正在读取异常单…</p>
    <div v-if="loadError" class="notice error" role="alert">
      <p>{{ loadError }}</p>
      <button class="btn" type="button" :disabled="busy" @click="load">重新读取异常单</button>
    </div>

    <template v-if="issue">
      <section class="surface issue-section">
        <header class="page-heading issue-heading">
          <div>
            <p class="eyebrow issue-code">{{ issue.code }} · {{ issue.storeName }} · {{ issue.businessDate }}</p>
            <h1>{{ issue.title }}</h1>
          </div>
          <span class="badge" :class="[issue.status, { returned: issue.reworkRequired }]">
            {{ issueStatus(issue) }}
          </span>
        </header>
        <dl class="issue-meta">
          <div>
            <dt>当前负责人</dt>
            <dd>{{ issue.assignee?.displayName ?? '—' }}</dd>
          </div>
          <div>
            <dt>异常等级</dt>
            <dd>{{ ISSUE_SEVERITY_NAMES[issue.severity ?? 'NORMAL'] }}</dd>
          </div>
          <div v-if="issue.inspection">
            <dt>来源检查项</dt>
            <dd>
              <RouterLink :to="'/inspections/' + encodeURIComponent(issue.inspection.id)">
                {{ issue.inspection.itemTitle }} →
              </RouterLink>
            </dd>
          </div>
          <template v-else-if="issue.source === 'AD_HOC'">
            <div><dt>来源</dt><dd>随手报</dd></div>
            <div><dt>发现区域</dt><dd>{{ issue.area }}</dd></div>
          </template>
          <template v-if="issue.inspection?.reading != null">
            <div><dt>原读数</dt><dd>{{ issue.inspection.reading }} {{ issue.inspection.unit }}</dd></div>
            <div><dt>合格范围</dt><dd>{{ inspectionRange(issue.inspection) }}</dd></div>
          </template>
          <div v-if="issue.dueAt">
            <dt>处理截止</dt>
            <dd>
              <time :datetime="issue.dueAt">{{ formatDateTime(issue.dueAt, issue.storeZoneId) }}</time>
              <span v-if="issue.overdue" class="badge issue-overdue">逾期 {{ overdueDuration(issue.overdueMinutes ?? 0) }}</span>
            </dd>
          </div>
        </dl>

        <div v-if="issue.reworkRequired && mostRecentReturn" class="issue-callout returned">
          <div class="section-title">
            <strong>店长已退回，请在原单补改</strong>
            <span>{{ mostRecentReturn.reviewedBy.displayName }} · {{ formatDateTime(mostRecentReturn.reviewedAt) }}</span>
          </div>
          <p>{{ mostRecentReturn.reason }}</p>
        </div>

        <section v-if="issue.handover" class="issue-callout handover" aria-labelledby="handover-heading">
          <div class="section-title">
            <h2 id="handover-heading">跨班交接 · {{ issue.handover.targetShiftName }}</h2>
            <span>{{ issue.handover.requestedBy.displayName }} · {{ formatDateTime(issue.handover.requestedAt) }}</span>
          </div>
          <p><strong>已处理　</strong>{{ issue.handover.done }}</p>
          <p><strong>下一步　</strong>{{ issue.handover.next }}</p>
          <p v-if="issue.handover.cancelledAt">原交接已因转派结束 · {{ formatDateTime(issue.handover.cancelledAt) }}</p>
          <p v-else-if="issue.handover.acceptedBy">
            {{ issue.handover.acceptedBy.displayName }} 已接手 · {{ formatDateTime(issue.handover.acceptedAt) }}
          </p>
          <p v-else-if="issue.status === 'AWAITING_ACCEPTANCE'">目标班次确认接手后转移责任。</p>
        </section>

        <div class="evidence-grid">
          <article class="evidence-slot">
            <header class="section-title">
              <h2>发现时照片</h2>
              <span class="badge AWAITING_ACCEPTANCE">现场留证</span>
            </header>
            <EvidencePhoto
              v-if="issue.found.attachmentId"
              :attachment-id="issue.found.attachmentId"
              label="发现异常时的现场照片"
            />
            <p v-else class="photo-empty">暂无发现时照片</p>
            <div class="evidence-caption">
              <p class="issue-muted">{{ issue.found.by.displayName }} · {{ formatDateTime(issue.found.at) }}</p>
              <p v-if="issue.found.note">{{ issue.found.note }}</p>
            </div>
          </article>
          <article class="evidence-slot">
            <header class="section-title">
              <h2>整改后照片</h2>
              <span v-if="!latest" class="badge">待提交</span>
              <span v-else-if="latest.review?.decision === 'RETURN'" class="badge returned">上次被退回</span>
              <span v-else-if="latest.review?.decision === 'APPROVE'" class="badge CLOSED">已通过</span>
              <span v-else class="badge AWAITING_REVIEW">{{ latest.sequence > 1 ? '补改重提' : '待店长复核' }}</span>
            </header>
            <EvidencePhoto
              v-if="latest?.attachmentId"
              :attachment-id="latest.attachmentId"
              :label="'第 ' + latest.sequence + ' 轮整改照片'"
            />
            <p v-else class="photo-empty">{{ latest ? '暂无本轮整改照片' : '尚未提交整改' }}</p>
            <div v-if="latest" class="evidence-caption">
              <p class="issue-muted">第 {{ latest.sequence }} 轮 · {{ latest.submittedBy.displayName }} · {{ formatDateTime(latest.submittedAt) }}</p>
              <p>{{ latest.note }}</p>
              <p v-if="latest.review?.decision === 'APPROVE' && latest.review.reason">
                <strong>复核备注　</strong>{{ latest.review.reason }}
              </p>
            </div>
          </article>
        </div>

        <details v-for="attempt in attempts.slice(1)" :key="attempt.id" class="attempt-history">
          <summary>第 {{ attempt.sequence }} 轮整改{{ attempt.review?.decision === 'RETURN' ? '（已退回）' : '' }}</summary>
          <div class="history-row">
            <div v-if="attempt.attachmentId" class="history-photo">
              <EvidencePhoto :attachment-id="attempt.attachmentId" :label="'第 ' + attempt.sequence + ' 轮历史整改照片'" />
            </div>
            <div>
              <p class="issue-muted">{{ attempt.submittedBy.displayName }} · {{ formatDateTime(attempt.submittedAt) }}</p>
              <p>{{ attempt.note }}</p>
              <p v-if="attempt.review">
                <strong>{{ attempt.review.decision === 'RETURN' ? '退回原因' : '复核通过' }}</strong>
                <span v-if="attempt.review.reason">　{{ attempt.review.reason }}</span>
              </p>
              <p v-if="attempt.review" class="issue-muted">
                {{ attempt.review.reviewedBy.displayName }} · {{ formatDateTime(attempt.review.reviewedAt) }}
              </p>
            </div>
          </div>
        </details>
      </section>

      <form v-if="canFix" id="fix-form" class="surface issue-section issue-form" @submit.prevent="submitFix">
        <div class="section-title">
          <h2>{{ issue.reworkRequired ? '提交本轮补改' : '提交本轮整改' }}</h2>
          <span class="badge">第 {{ (latest?.sequence ?? 0) + 1 }} 轮</span>
        </div>
        <label for="fix-note">整改说明</label>
        <textarea id="fix-note" v-model="fixNote" required rows="3" placeholder="写明采取的措施和处理结果" :disabled="saving || loading" />
        <fieldset class="issue-upload">
          <legend>本轮整改照片</legend>
          <EvidenceUpload v-model="fixPhoto" :store-id="issue.storeId" :disabled="saving || loading" @busy="uploading = $event" />
        </fieldset>
      </form>

      <section v-if="canReview" class="surface issue-section issue-form" aria-labelledby="review-heading">
        <h2 id="review-heading">复核第 {{ latest?.sequence }} 轮整改</h2>
        <label for="approve-note">通过备注（选填）</label>
        <textarea id="approve-note" v-model="approveNote" rows="2" :disabled="saving || loading" />
      </section>

      <section class="surface issue-section" aria-labelledby="timeline-heading">
        <h2 id="timeline-heading">全流程流转记录（共 {{ issue.timeline.length }} 条）</h2>
        <ol v-if="issue.timeline.length" class="issue-timeline">
          <li v-for="(entry, index) in issue.timeline" :key="index" :data-event="entry.type">
            <div class="timeline-header">
              <strong>{{ ISSUE_EVENT_NAMES[entry.type] }}</strong>
              <span>{{ entry.by.displayName }}</span>
              <time :datetime="entry.at">{{ formatDateTime(entry.at, issue.storeZoneId) }}</time>
            </div>
            <p v-if="entry.note">{{ entry.note }}</p>
          </li>
        </ol>
        <p v-else class="empty">暂无流转记录</p>
      </section>

      <footer v-if="canHandover || canAccept || canFix || canReview || canReassign || canFollowUp || actionError" class="surface issue-actions">
        <div v-if="actionError" ref="actionErrorPanel" class="notice error action-error" role="alert" tabindex="-1">
          {{ actionError }}
          <button class="btn" type="button" :disabled="busy" @click="load">重新读取状态</button>
        </div>
        <p v-if="saving" class="saving" role="status">正在保存…</p>
        <button v-if="canHandover" class="btn" type="button" :disabled="busy" @click="openHandover">交给下一班</button>
        <button v-if="canFix" class="btn primary" type="submit" form="fix-form" :disabled="busy">
          {{ issue.reworkRequired ? '提交补改，待店长复核' : '提交整改，待店长复核' }}
        </button>
        <button v-if="canAccept" class="btn primary" type="button" :disabled="busy" @click="acceptHandover">确认接手</button>
        <button v-if="canReassign" class="btn" type="button" :disabled="busy" @click="openReassignment">转派异常</button>
        <button v-if="canFollowUp" class="btn" type="button" :disabled="busy" @click="openFollowUp">记录跟进</button>
        <button v-if="canReview" class="btn return-button" type="button" :disabled="busy" @click="openReturn">退回补改</button>
        <button v-if="canReview" class="btn primary approve-button" type="button" :disabled="busy" @click="approveFix">通过并关单</button>
      </footer>

      <dialog v-if="canHandover" ref="handoverDialog" class="issue-dialog" aria-labelledby="handover-dialog-title" @cancel="preventCancelWhileSaving">
        <form class="issue-form" @submit.prevent="submitHandover">
          <h2 id="handover-dialog-title">交给下一班</h2>
          <p>接班员工确认后，将成为此异常单的负责人。</p>
          <label for="handover-shift">接班班次</label>
          <select id="handover-shift" v-model="targetShiftId" required :disabled="saving">
            <option disabled value="">请选择</option>
            <option v-for="target in issue.handoverTargets" :key="target.id" :value="target.id">{{ target.name }}</option>
          </select>
          <p v-if="!issue.handoverTargets.length" class="empty">暂无可交接的班次</p>
          <label for="handover-done">已处理事项</label>
          <textarea id="handover-done" v-model="handoverDone" required rows="2" :disabled="saving" />
          <label for="handover-next">下一步</label>
          <textarea id="handover-next" v-model="handoverNext" required rows="2" :disabled="saving" />
          <p v-if="dialogError" class="notice error" role="alert">{{ dialogError }}</p>
          <div class="dialog-actions">
            <button class="btn" type="button" :disabled="saving" @click="handoverDialog?.close()">取消</button>
            <button v-if="dialogStale" class="btn primary" type="button" @click="handoverDialog?.close(); load()">重新读取状态</button>
            <button v-else class="btn primary" type="submit" :disabled="saving || !issue.handoverTargets.length">
              {{ saving ? '提交中…' : '确认交接' }}
            </button>
          </div>
        </form>
      </dialog>

      <dialog v-if="canReassign" ref="reassignDialog" class="issue-dialog" aria-labelledby="reassign-dialog-title" @cancel="preventCancelWhileSaving">
        <form class="issue-form" @submit.prevent="submitReassignment">
          <h2 id="reassign-dialog-title">转派异常</h2>
          <label for="reassign-target">接手店员与班次</label>
          <select id="reassign-target" v-model="reassignTarget" required :disabled="saving">
            <option disabled :value="undefined">请选择</option>
            <option v-for="target in issue.reassignmentTargets" :key="target.accountId + '/' + target.shiftId" :value="target">
              {{ target.displayName }} · {{ target.shiftName }}
            </option>
          </select>
          <label for="reassign-note">转派原因</label>
          <textarea id="reassign-note" v-model="reassignNote" required maxlength="2000" rows="3" :disabled="saving" />
          <p v-if="dialogError" class="notice error" role="alert">{{ dialogError }}</p>
          <div class="dialog-actions">
            <button class="btn" type="button" :disabled="saving" @click="reassignDialog?.close()">取消</button>
            <button v-if="dialogStale" class="btn primary" type="button" @click="reassignDialog?.close(); load()">重新读取状态</button>
            <button v-else class="btn primary" type="submit" :disabled="saving">{{ saving ? '提交中…' : '确认转派' }}</button>
          </div>
        </form>
      </dialog>

      <dialog v-if="canFollowUp" ref="followUpDialog" class="issue-dialog" aria-labelledby="follow-up-dialog-title" @cancel="preventCancelWhileSaving">
        <form class="issue-form" @submit.prevent="submitFollowUp">
          <h2 id="follow-up-dialog-title">记录跟进</h2>
          <label for="follow-up-note">跟进备注</label>
          <textarea id="follow-up-note" v-model="followUpNote" required maxlength="2000" rows="3" :disabled="saving" />
          <p v-if="dialogError" class="notice error" role="alert">{{ dialogError }}</p>
          <div class="dialog-actions">
            <button class="btn" type="button" :disabled="saving" @click="followUpDialog?.close()">取消</button>
            <button v-if="dialogStale" class="btn primary" type="button" @click="followUpDialog?.close(); load()">重新读取状态</button>
            <button v-else class="btn primary" type="submit" :disabled="saving">{{ saving ? '保存中…' : '保存跟进' }}</button>
          </div>
        </form>
      </dialog>

      <dialog v-if="canReview" ref="returnDialog" class="issue-dialog" aria-labelledby="return-dialog-title" @cancel="preventCancelWhileSaving">
        <form class="issue-form" @submit.prevent="returnFix">
          <h2 id="return-dialog-title">退回第 {{ latest?.sequence }} 轮整改</h2>
          <p>退回给 {{ latest?.submittedBy.displayName }} 补改。</p>
          <label for="return-reason">退回原因</label>
          <textarea id="return-reason" v-model="returnReason" required rows="3" placeholder="写明需要补改的具体事项" :disabled="saving" />
          <p v-if="dialogError" class="notice error" role="alert">{{ dialogError }}</p>
          <div class="dialog-actions">
            <button class="btn" type="button" :disabled="saving" @click="returnDialog?.close()">取消</button>
            <button v-if="dialogStale" class="btn primary" type="button" @click="returnDialog?.close(); load()">重新读取状态</button>
            <button v-else class="btn primary" type="submit" :disabled="saving">{{ saving ? '提交中…' : '确认退回' }}</button>
          </div>
        </form>
      </dialog>
    </template>
  </div>
</template>

<style scoped>
.issue-view { display: grid; gap: 12px; overflow-wrap: anywhere; }
.issue-section { min-width: 0; padding: 18px; }
.issue-section h2, .issue-dialog h2 { margin: 0; font-size: 15px; }
.issue-heading, .section-title, .timeline-header { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.issue-heading, .section-title { justify-content: space-between; }
.issue-heading h1 { margin: 4px 0 0; }
.issue-code, .issue-muted { color: #556270; font-size: 12px; }
.issue-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px 32px;
  margin: 14px 0 0;
  padding: 12px;
  border: 1px solid #dce2e8;
  border-radius: 6px;
  background: #fafbfd;
}
.issue-meta dt { color: #556270; font-size: 12px; }
.issue-meta dd { margin: 2px 0 0; font-weight: 600; }
.issue-meta a { color: #1b5e8a; }
.issue-overdue { margin-inline-start: 6px; color: var(--status-danger-fg); background: var(--status-danger-bg); border-color: var(--status-danger-bd); }
.issue-callout { margin: 12px 0 0; padding: 12px 14px; border: 1px solid; border-radius: 10px; }
.issue-callout p, .evidence-caption p, .history-row p, .issue-dialog p { margin: 4px 0 0; }
.issue-callout .section-title > span { font-size: 12px; }
.issue-callout.handover, .badge.AWAITING_ACCEPTANCE { color: #7a4004; background: #fff3e2; border-color: #f2be78; }
.issue-callout.returned, .badge.returned { color: #9b2720; background: #feeceb; border-color: #f3a6a0; }
.badge.AWAITING_REVIEW:not(.returned) { color: #4c389c; background: #f1eeff; border-color: #c4b8f7; }
.badge.CLOSED { color: #166534; background: #e8f5ee; border-color: #9fd4b5; }
.evidence-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; margin-top: 14px; }
.evidence-slot { overflow: hidden; border: 1px solid #dce2e8; border-radius: 10px; background: #fafbfd; }
.evidence-slot header { padding: 8px 12px; border-bottom: 1px solid #dce2e8; background: #f1f4f8; }
.evidence-slot h2 { font-size: 13px; }
.evidence-slot :deep(figcaption) { display: none; }
.evidence-slot :deep(.evidence-photo a) { border: 0; border-radius: 0; }
.evidence-caption { padding: 8px 12px 12px; border-top: 1px solid #dce2e8; }
.photo-empty {
  display: grid;
  min-height: 96px;
  margin: 0;
  padding: 12px;
  place-items: center;
  text-align: center;
  color: #556270;
  font-size: 13px;
}
.attempt-history { margin-top: 10px; padding: 10px 12px; border: 1px dashed #c3cdd7; border-radius: 6px; background: #fafbfd; }
.attempt-history summary { cursor: pointer; color: #43515f; font-weight: 600; }
.history-row { display: flex; flex-wrap: wrap; gap: 12px; align-items: center; margin-top: 10px; }
.history-photo { width: min(120px, 100%); }
.issue-form { display: grid; gap: 8px; }
.issue-form label, .issue-upload legend { font-size: 13px; font-weight: 600; }
.issue-form textarea, .issue-form select {
  min-height: 42px;
  width: 100%;
  padding: 8px 10px;
  border: 1px solid #c3cdd7;
  border-radius: 6px;
  background: white;
  font: inherit;
}
.issue-form textarea { resize: vertical; }
.issue-upload { min-width: 0; margin: 0; padding: 6px 0 0; border: 0; }
.issue-upload legend { padding: 0; }
.issue-timeline { list-style: none; margin: 12px 0 0; padding: 0; }
.issue-timeline li { position: relative; padding: 0 0 14px 17px; margin-left: 4px; border-left: 2px solid #dce2e8; }
.issue-timeline li:last-child { padding-bottom: 0; border-color: transparent; }
.issue-timeline li::before { position: absolute; left: -5px; top: 6px; width: 8px; height: 8px; border-radius: 50%; background: #1b5e8a; content: ''; }
.issue-timeline [data-event="RETURNED"]::before { background: #b42318; }
.issue-timeline [data-event="CLOSED"]::before { background: #166534; }
.issue-timeline [data-event="CREATED"]::before,
.issue-timeline [data-event="HANDOVER_REQUESTED"]::before { background: #9a4b00; }
.timeline-header { color: #556270; font-size: 12px; }
.timeline-header strong { color: #18212b; }
.issue-timeline p { margin: 3px 0 0; }
.issue-actions { position: sticky; bottom: 0; z-index: 1; display: flex; flex-wrap: wrap; gap: 8px; padding: 10px; }
.issue-actions > .btn { flex: 1; min-height: 42px; }
.issue-actions > .approve-button { background: #166534; border-color: #166534; color: white; }
.issue-actions > .return-button { color: #9b2720; border-color: #f3a6a0; }
.action-error, .saving { flex: 0 0 100%; margin: 0; }
.action-error .btn { margin: 4px; }
.issue-dialog {
  width: min(440px, calc(100% - 24px));
  max-height: calc(100% - 24px);
  padding: 18px;
  border: 1px solid #dce2e8;
  border-radius: 10px;
  color: #18212b;
}
.issue-dialog::backdrop { background: rgb(24 33 43 / 55%); }
.dialog-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 4px; }
@media (max-width: 640px) {
  .issue-section { padding: 12px; }
  .evidence-grid { gap: 8px; }
  .evidence-slot header, .evidence-caption { padding: 6px 8px; }
}
</style>
