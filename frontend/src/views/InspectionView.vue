<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { api, ApiError, messageFor, type InspectionDetail } from '../api'
import EvidencePhoto from '../components/EvidencePhoto.vue'
import EvidenceUpload from '../components/EvidenceUpload.vue'
import { clearInspectionDraft, inspectionDraftKey, readInspectionDraft, saveInspectionDraft, type InspectionDraftItem } from '../inspectionDraft'
import {
  formatDateTime, INSPECTION_REFRESH_MS, inspectionRange, inspectionResultName, inspectionStatus,
  inspectionTypeName, inspectionWindow, isInspectionDecimal,
} from '../presentation'

type DraftItem = InspectionDetail['items'][number] & { notApplicableNote: string; localFile: File | null; uploading: boolean }
type DraftStatus = 'empty' | 'saving' | 'saved' | 'error'

const props = defineProps<{ accountId: string }>()
const emit = defineEmits<{ changed: [] }>()
const route = useRoute()
const id = String(route.params.id)
const inspection = ref<InspectionDetail>()
const draftItems = ref<DraftItem[]>([])
const reading = ref(true)
const submitting = ref(false)
const triedSubmit = ref(false)
const refreshError = ref('')
const submitError = ref('')
const online = ref(navigator.onLine)
const draftStatus = ref<DraftStatus>('empty')
const canSubmit = computed(() => inspection.value?.allowedActions.includes('SUBMIT') ?? false)
const uploading = computed(() => draftItems.value.some((item) => item.uploading))
let activeDraftKey: string | undefined
let saveSequence = 0
let disposed = false

function draftSnapshot(): InspectionDraftItem[] {
  return draftItems.value.map(({ id, result, reading, note, notApplicableNote, attachmentId, localFile }) => ({
    id, result, reading, note: note ?? '', notApplicableNote, attachmentId, localFile,
  }))
}

watch(draftSnapshot, (items) => {
  const key = activeDraftKey
  if (!key) return
  const sequence = ++saveSequence
  draftStatus.value = 'saving'
  function finished(status: DraftStatus) {
    if (!disposed && activeDraftKey === key && sequence === saveSequence) draftStatus.value = status
  }
  void saveInspectionDraft(key, items).then(() => finished('saved'), () => finished('error'))
}, { flush: 'sync' })

function showInspection(detail: InspectionDetail, drafts: InspectionDraftItem[] = []) {
  activeDraftKey = undefined
  const previous = new Map(drafts.map((item) => [item.id, item]))
  draftItems.value = detail.items.map((item) => {
    const draft = previous.get(item.id)
    return {
      ...item,
      result: draft ? draft.result : item.result,
      reading: draft?.reading ?? item.reading,
      note: (draft ? draft.note : item.note) ?? '',
      notApplicableNote: draft?.notApplicableNote ?? '',
      attachmentId: (draft ? draft.attachmentId : item.attachmentId) ?? null,
      localFile: draft?.localFile ?? null,
      uploading: false,
    }
  })
  inspection.value = detail
}

async function restoreInspection(detail: InspectionDetail) {
  const key = inspectionDraftKey(props.accountId, detail.storeId, detail.id)
  let drafts: InspectionDraftItem[] | undefined
  let status: DraftStatus = 'empty'
  if (detail.allowedActions.includes('SUBMIT')) {
    // 另一页切换账号会改变共享会话，重新确认身份后才读取本机草稿。
    await api.confirmAccount(props.accountId)
    if (disposed) return
    if (activeDraftKey === key) {
      drafts = draftSnapshot()
      status = draftStatus.value
    } else {
      try {
        drafts = await readInspectionDraft(key)
        if (drafts?.length) status = 'saved'
      } catch {
        status = 'error'
      }
    }
  }
  if (disposed) return
  showInspection(detail, drafts)
  draftStatus.value = status
  if (detail.allowedActions.includes('SUBMIT')) activeDraftKey = key
  if (detail.status === 'SUBMITTED') void clearInspectionDraft(key).catch(() => {})
}

async function refresh() {
  reading.value = true
  refreshError.value = ''
  try {
    const detail = await api.inspection(id)
    if (disposed) return
    await restoreInspection(detail)
    submitError.value = ''
  } catch (error) {
    if (disposed) return
    if (error instanceof ApiError && (error.status === 403 || error.status === 404)) {
      activeDraftKey = undefined
      inspection.value = undefined
      draftItems.value = []
    }
    refreshError.value = messageFor(error)
  } finally {
    reading.value = false
  }
}

function outcome(item: DraftItem) {
  if (!canSubmit.value || item.inputType !== 'NUMERIC' || item.result === 'NOT_APPLICABLE') return item.result
  const reading = item.reading?.trim() ?? ''
  if (!isInspectionDecimal(reading)) return null
  const value = Number(reading)
  const below = item.minValue != null && value < Number(item.minValue)
  const above = item.maxValue != null && value > Number(item.maxValue)
  return below || above ? 'FAIL' : 'PASS'
}

function markNotApplicable(item: DraftItem, event: Event) {
  item.result = (event.target as HTMLInputElement).checked ? 'NOT_APPLICABLE' : null
}

function checkItemError(item: DraftItem, result = outcome(item)) {
  if (!result) {
    if (item.inputType !== 'NUMERIC') return '请选择检查结果。'
    return item.reading?.trim() ? '读数最多 9 位整数和 3 位小数。' : '请填写读数。'
  }
  if (result === 'NOT_APPLICABLE') {
    if (item.allowNotApplicable !== true) return '此检查项须填写实际结果。'
    if (!item.notApplicableNote.trim()) return '请填写不适用原因。'
  }
  if (result === 'FAIL') {
    if (!item.note?.trim()) return '请填写异常情况说明。'
    if (item.localFile && !item.attachmentId) return '请先上传已选照片。'
    if (item.requiresPhotoOnFailure && !item.attachmentId) return '请上传现场照片。'
  }
  return ''
}

async function submit() {
  if (!canSubmit.value || !online.value || reading.value || submitting.value || uploading.value) return
  triedSubmit.value = true
  submitError.value = ''
  const items: Parameters<typeof api.submitInspection>[1]['items'] = []
  for (const item of draftItems.value) {
    const result = outcome(item)
    if (!result || checkItemError(item, result)) {
      await nextTick()
      document.getElementById(`check-error-${item.id}`)?.focus()
      return
    }
    items.push({
      itemId: item.id,
      // 数值只发送实际读数，最终结果由服务端依据检查单快照计算。
      ...(item.inputType === 'NUMERIC' && result !== 'NOT_APPLICABLE' ? { reading: item.reading?.trim() } : { result }),
      note: result === 'NOT_APPLICABLE' ? item.notApplicableNote.trim() : result === 'FAIL' ? item.note?.trim() ?? '' : null,
      attachmentId: result === 'FAIL' ? item.attachmentId : null,
    })
  }

  const submittedDraftKey = activeDraftKey
  submitting.value = true
  try {
    const detail = await api.submitInspection(id, { items }, props.accountId)
    if (submittedDraftKey) await clearInspectionDraft(submittedDraftKey).catch(() => {})
    if (disposed) return
    showInspection(detail)
    draftStatus.value = 'empty'
    triedSubmit.value = false
    emit('changed')
    await refresh()
  } catch (error) {
    submitError.value = messageFor(error)
    if (error instanceof ApiError && error.status === 404 && items.some((item) => item.attachmentId)) {
      submitError.value += ' 如照片已过期，请在对应检查项重新上传。'
    }
  } finally {
    submitting.value = false
  }
}

let refreshTimer: number | undefined
function updateOnline() {
  online.value = navigator.onLine
}

onMounted(() => {
  window.addEventListener('online', updateOnline)
  window.addEventListener('offline', updateOnline)
  void refresh()
  refreshTimer = window.setInterval(() => {
    if (document.visibilityState === 'visible' && !reading.value && inspection.value?.status === 'UPCOMING') void refresh()
  }, INSPECTION_REFRESH_MS)
})
onUnmounted(() => {
  disposed = true
  window.clearInterval(refreshTimer)
  window.removeEventListener('online', updateOnline)
  window.removeEventListener('offline', updateOnline)
})
</script>

<template>
  <section class="inspection-view">
    <RouterLink class="btn back-link" to="/">← 返回工作台</RouterLink>

    <p v-if="reading && !inspection" class="empty" role="status">正在读取检查单…</p>
    <div v-if="refreshError" class="notice error" role="alert">
      <p>{{ refreshError }}</p>
      <button type="button" class="btn" :disabled="reading || submitting || uploading" @click="refresh">重新读取</button>
    </div>

    <template v-if="inspection">
      <header class="page-heading inspection-heading">
        <div>
          <p class="eyebrow">{{ inspectionTypeName(inspection.inspectionType) }}<template v-if="inspection.roundName"> · {{ inspection.roundName }}</template> · {{ inspection.storeName }} · {{ inspection.businessDate }} · <template v-if="inspection.inspectionType === 'SPOT'">整改班次 </template>{{ inspection.shiftName }}</p>
          <h1>{{ inspection.title }}</h1>
          <p v-if="inspection.availableAt" class="inspection-time">{{ inspectionWindow(inspection) }}</p>
          <p v-if="inspection.submittedAt" class="inspection-time">提交于 {{ formatDateTime(inspection.submittedAt, inspection.storeZoneId) }}</p>
          <p v-else-if="!inspection.availableAt" class="inspection-time">应交时间 {{ formatDateTime(inspection.dueAt, inspection.storeZoneId) }}</p>
        </div>
        <span class="badge" :class="`inspection-${inspection.status.toLowerCase()}`">
          {{ inspectionStatus(inspection.status) }}
        </span>
      </header>

      <p v-if="!draftItems.length" class="empty">这份检查单暂无检查项。</p>
      <form v-else class="inspection-form" :aria-busy="reading || submitting" novalidate @submit.prevent="submit">
        <div v-if="canSubmit" class="inspection-progress">
          <strong>检查项目</strong>
          <span>已填 {{ draftItems.filter(outcome).length }} / {{ draftItems.length }} 项</span>
        </div>
        <p v-if="canSubmit && !online" class="notice" role="status">当前离线，已打开的检查仍可填写，联网后再上传和提交。</p>
        <p v-if="canSubmit && draftStatus === 'error'" class="notice error" role="alert">草稿保存失败，请勿关闭此页面。</p>
        <p v-else-if="canSubmit && draftStatus !== 'empty'" class="draft-status" role="status">
          {{ draftStatus === 'saving' ? '正在保存草稿…' : '草稿已保存到此设备' }}
        </p>

        <article
          v-for="(item, index) in draftItems"
          :key="item.id"
          class="surface inspection-item"
          :class="{ 'inspection-item-failed': outcome(item) === 'FAIL' }"
        >
          <div class="inspection-item-heading">
            <div class="inspection-item-name">
              <div class="inspection-item-meta">
                <span>{{ item.area }}</span>
                <span v-if="canSubmit && item.createsIssue" class="inspection-rule">异常时建单</span>
              </div>
              <h2 :id="`check-title-${item.id}`">{{ index + 1 }}. {{ item.title }}</h2>
            </div>

            <fieldset
              v-if="canSubmit && (item.inputType !== 'NUMERIC' || item.allowNotApplicable === true)"
              class="inspection-result"
              :aria-labelledby="`check-title-${item.id}`"
              :disabled="submitting || reading || item.uploading"
            >
              <template v-if="item.inputType !== 'NUMERIC'">
                <label class="inspection-choice normal">
                  <input v-model="item.result" type="radio" :name="`check-result-${item.id}`" value="PASS" />
                  <span>正常</span>
                </label>
                <label class="inspection-choice abnormal">
                  <input v-model="item.result" type="radio" :name="`check-result-${item.id}`" value="FAIL" />
                  <span>异常</span>
                </label>
              </template>
              <label v-if="item.allowNotApplicable === true" class="inspection-choice not-applicable">
                <input v-if="item.inputType === 'NUMERIC'" type="checkbox" :checked="item.result === 'NOT_APPLICABLE'" @change="markNotApplicable(item, $event)" />
                <input v-else v-model="item.result" type="radio" :name="`check-result-${item.id}`" value="NOT_APPLICABLE" />
                <span>不适用</span>
              </label>
            </fieldset>
            <span v-else-if="!canSubmit" class="badge" :class="item.result === 'PASS' ? 'inspection-submitted' : item.result === 'FAIL' ? 'inspection-overdue' : ''">
              {{ inspectionResultName(item.result) }}
            </span>
          </div>

          <div v-if="item.inputType === 'NUMERIC'" class="inspection-item-details">
            <p v-if="!canSubmit && item.reading != null" class="inspection-saved-note">原读数 {{ item.reading }} {{ item.unit }}</p>
            <p :id="`check-range-${item.id}`" class="inspection-saved-note">合格范围 {{ inspectionRange(item) }}</p>
            <template v-if="canSubmit && item.result !== 'NOT_APPLICABLE'">
              <label class="inspection-note" :for="`check-reading-${item.id}`">读数（{{ item.unit }}）</label>
              <input :id="`check-reading-${item.id}`" v-model="item.reading" type="text"
                :aria-describedby="`check-range-${item.id}`" :disabled="submitting || reading || item.uploading" />
              <p class="inspection-preview" aria-live="polite">
                <span v-if="outcome(item)" class="badge" :class="outcome(item) === 'PASS' ? 'inspection-submitted' : 'inspection-overdue'">
                  {{ outcome(item) === 'PASS' ? '在合格范围内' : '超出合格范围' }}
                </span>
              </p>
            </template>
          </div>

          <div v-if="canSubmit && item.result === 'NOT_APPLICABLE'" class="inspection-item-details">
            <label class="inspection-note" :for="`check-note-${item.id}`">不适用原因 <span aria-hidden="true">*</span></label>
            <textarea :id="`check-note-${item.id}`" v-model="item.notApplicableNote" rows="3" required :disabled="submitting || reading"></textarea>
          </div>
          <div v-else-if="canSubmit && outcome(item) === 'FAIL'" class="inspection-item-details">
            <label class="inspection-note" :for="`check-note-${item.id}`">异常情况说明 <span aria-hidden="true">*</span></label>
            <textarea
              :id="`check-note-${item.id}`"
              v-model="item.note"
              placeholder="说明异常位置和已采取的临时措施"
              rows="3"
              required
              :disabled="submitting || reading"
            ></textarea>
            <p class="inspection-note">
              现场照片 <span v-if="item.requiresPhotoOnFailure">（必传）</span><template v-else>（选传）</template>
            </p>
            <EvidenceUpload
              v-model="item.attachmentId"
              v-model:local-file="item.localFile"
              :store-id="inspection.storeId"
              :account-id="accountId"
              :disabled="submitting || reading"
              @busy="item.uploading = $event"
            />
          </div>
          <div v-else-if="!canSubmit && (item.note || item.attachmentId || item.issueId)" class="inspection-item-details">
            <p v-if="item.note" class="inspection-saved-note"><strong v-if="item.result === 'NOT_APPLICABLE'">不适用原因 </strong>{{ item.note }}</p>
            <EvidencePhoto v-if="item.attachmentId" :attachment-id="item.attachmentId" label="异常现场照片" />
            <RouterLink v-if="item.issueId" class="btn inspection-link" :to="`/issues/${encodeURIComponent(item.issueId)}`">
              查看关联异常 →
            </RouterLink>
          </div>

          <p
            v-if="canSubmit && triedSubmit && checkItemError(item)"
            :id="`check-error-${item.id}`"
            class="inspection-error"
            tabindex="-1"
          >{{ item.title }} · {{ checkItemError(item) }}</p>
        </article>

        <div v-if="canSubmit" class="inspection-submit">
          <div v-if="submitError" class="notice error" role="alert">
            <p>{{ submitError }}</p>
            <button type="button" class="btn" :disabled="reading || submitting || uploading" @click="refresh">重新读取</button>
          </div>
          <button type="submit" class="btn primary" :disabled="!online || reading || submitting || uploading">
            {{ submitting ? '正在提交…' : uploading ? '等待照片上传…' : `提交${inspectionTypeName(inspection.inspectionType)}` }}
          </button>
        </div>
      </form>
    </template>
  </section>
</template>

<style scoped>
.inspection-view,
.inspection-form {
  display: grid;
  gap: 12px;
}

.back-link,
.inspection-link {
  justify-self: start;
}

.inspection-heading,
.inspection-item-heading,
.inspection-progress {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.inspection-heading .badge,
.inspection-item-heading .badge {
  flex-shrink: 0;
}

.inspection-time,
.inspection-item-meta,
.inspection-progress,
.draft-status {
  color: var(--ink-secondary);
  font-size: 12px;
}

.draft-status { margin: 0; }

.inspection-time {
  margin: 5px 0 0;
}

.inspection-progress {
  align-items: center;
}

.inspection-pending {
  color: var(--status-warn-fg);
  background: var(--status-warn-bg);
  border-color: var(--status-warn-bd);
}

.inspection-submitted {
  color: var(--status-ok-fg);
  background: var(--status-ok-bg);
  border-color: var(--status-ok-bd);
}

.inspection-overdue {
  color: var(--status-danger-fg);
  background: var(--status-danger-bg);
  border-color: var(--status-danger-bd);
}

.inspection-item {
  padding: 12px;
}

.inspection-item-failed {
  background: #fffdf8;
  border-color: var(--status-warn-bd);
}

.inspection-item-name {
  min-width: 0;
  overflow-wrap: anywhere;
}

.inspection-item-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 6px;
}

.inspection-item h2 {
  font-size: 14px;
  margin: 3px 0 0;
}

.inspection-rule {
  border-radius: 4px;
  padding: 1px 6px;
  color: var(--brand);
  background: var(--brand-soft);
  font-size: 11px;
}

.inspection-result {
  display: flex;
  flex: none;
  margin: 0;
  padding: 0;
  min-inline-size: 0;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
}

.inspection-choice {
  position: relative;
  cursor: pointer;
}

.inspection-choice + .inspection-choice {
  border-left: 1px solid var(--border-strong);
}

.inspection-choice input {
  position: absolute;
  opacity: 0;
  inset: 0;
  width: 100%;
  height: 100%;
  margin: 0;
  cursor: inherit;
}

.inspection-choice span {
  display: grid;
  place-items: center;
  min-width: 44px;
  min-height: 44px;
  padding-inline: 7px;
  border-radius: 5px;
  color: var(--ink-secondary);
  font-size: 12px;
  font-weight: 650;
}

.inspection-choice input:focus-visible + span {
  outline: 2px solid var(--brand);
  outline-offset: -2px;
}

.inspection-choice.normal input:checked + span {
  background: var(--status-ok-bg);
  color: var(--status-ok-fg);
}

.inspection-choice.abnormal input:checked + span {
  background: var(--status-danger-bg);
  color: var(--status-danger-fg);
}

.inspection-choice.not-applicable input:checked + span {
  background: var(--brand-soft);
  color: var(--brand-hover);
}

.inspection-preview { margin: 0; }

.inspection-item-details {
  display: grid;
  gap: 8px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px dashed var(--border-subtle);
}

.inspection-item-failed .inspection-item-details {
  border-color: var(--status-warn-bd);
}

.inspection-note {
  font-size: 13px;
  font-weight: 650;
  margin: 0;
}

.inspection-note span,
.inspection-error {
  color: var(--status-danger-fg);
}

.inspection-item-details textarea {
  width: 100%;
}

.inspection-saved-note {
  margin: 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.inspection-error {
  margin: 8px 0 0;
  font-size: 13px;
  scroll-margin-bottom: 70px;
}

.inspection-submit {
  position: sticky;
  bottom: 0;
  z-index: 1;
  display: grid;
  gap: 8px;
  padding: 10px 0 max(10px, env(safe-area-inset-bottom));
  background: var(--bg-canvas);
  border-top: 1px solid var(--border-subtle);
}

.notice p {
  margin: 0 0 8px;
}
</style>
