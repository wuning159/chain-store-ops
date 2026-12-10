<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { api, ApiError, messageFor, type InspectionDetail } from '../api'
import EvidencePhoto from '../components/EvidencePhoto.vue'
import EvidenceUpload from '../components/EvidenceUpload.vue'
import { formatDateTime, INSPECTION_REFRESH_MS, inspectionStatus, inspectionTypeName, inspectionWindow } from '../presentation'

type DraftItem = InspectionDetail['items'][number] & { uploading: boolean }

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
const canSubmit = computed(() => inspection.value?.allowedActions.includes('SUBMIT') ?? false)
const uploading = computed(() => draftItems.value.some((item) => item.uploading))

function showInspection(detail: InspectionDetail, keepDraft: boolean) {
  const previous = new Map(
    keepDraft && detail.allowedActions.includes('SUBMIT') ? draftItems.value.map((item) => [item.id, item]) : [],
  )
  draftItems.value = detail.items.map((item) => {
    const draft = previous.get(item.id)
    return {
      ...item,
      result: draft ? draft.result : item.result,
      note: (draft ? draft.note : item.note) ?? '',
      attachmentId: (draft ? draft.attachmentId : item.attachmentId) ?? null,
      uploading: false,
    }
  })
  inspection.value = detail
}

async function refresh() {
  reading.value = true
  refreshError.value = ''
  try {
    showInspection(await api.inspection(id), canSubmit.value)
    submitError.value = ''
  } catch (error) {
    if (error instanceof ApiError && (error.status === 403 || error.status === 404)) {
      inspection.value = undefined
      draftItems.value = []
    }
    refreshError.value = messageFor(error)
  } finally {
    reading.value = false
  }
}

function checkItemError(item: DraftItem) {
  if (!item.result) return '请选择检查结果。'
  if (item.result === 'FAIL') {
    if (!item.note?.trim()) return '请填写异常情况说明。'
    if (item.requiresPhotoOnFailure && !item.attachmentId) return '请上传现场照片。'
  }
  return ''
}

async function submit() {
  if (!canSubmit.value || reading.value || submitting.value || uploading.value) return
  triedSubmit.value = true
  submitError.value = ''
  const items: Parameters<typeof api.submitInspection>[1]['items'] = []
  for (const item of draftItems.value) {
    if (!item.result || checkItemError(item)) {
      await nextTick()
      document.getElementById(`check-error-${item.id}`)?.focus()
      return
    }
    items.push({
      itemId: item.id,
      result: item.result,
      note: item.result === 'FAIL' ? item.note?.trim() ?? '' : null,
      attachmentId: item.result === 'FAIL' ? item.attachmentId : null,
    })
  }

  submitting.value = true
  try {
    showInspection(await api.submitInspection(id, { items }), false)
    triedSubmit.value = false
    emit('changed')
    await refresh()
  } catch (error) {
    submitError.value = messageFor(error)
  } finally {
    submitting.value = false
  }
}

let refreshTimer: number | undefined
onMounted(() => {
  void refresh()
  refreshTimer = window.setInterval(() => {
    if (document.visibilityState === 'visible' && !reading.value && inspection.value?.status === 'UPCOMING') void refresh()
  }, INSPECTION_REFRESH_MS)
})
onUnmounted(() => window.clearInterval(refreshTimer))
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
          <p class="eyebrow">{{ inspectionTypeName(inspection.inspectionType) }}<template v-if="inspection.roundName"> · {{ inspection.roundName }}</template> · {{ inspection.storeName }} · {{ inspection.businessDate }} · {{ inspection.shiftName }}</p>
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
          <span>已填 {{ draftItems.filter((item) => item.result).length }} / {{ draftItems.length }} 项</span>
        </div>

        <article
          v-for="(item, index) in draftItems"
          :key="item.id"
          class="surface inspection-item"
          :class="{ 'inspection-item-failed': item.result === 'FAIL' }"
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
              v-if="canSubmit"
              class="inspection-result"
              :aria-labelledby="`check-title-${item.id}`"
              :disabled="submitting || reading || item.uploading"
            >
              <label class="inspection-choice normal">
                <input v-model="item.result" type="radio" :name="`check-result-${item.id}`" value="PASS" />
                <span>正常</span>
              </label>
              <label class="inspection-choice abnormal">
                <input v-model="item.result" type="radio" :name="`check-result-${item.id}`" value="FAIL" />
                <span>异常</span>
              </label>
            </fieldset>
            <span v-else class="badge" :class="item.result === 'PASS' ? 'inspection-submitted' : item.result === 'FAIL' ? 'inspection-overdue' : ''">
              {{ item.result === 'PASS' ? '正常' : item.result === 'FAIL' ? '异常' : '未填报' }}
            </span>
          </div>

          <div v-if="canSubmit && item.result === 'FAIL'" class="inspection-item-details">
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
              :store-id="inspection.storeId"
              :disabled="submitting || reading"
              @busy="item.uploading = $event"
            />
          </div>
          <div v-else-if="!canSubmit && (item.note || item.attachmentId || item.issueId)" class="inspection-item-details">
            <p v-if="item.note" class="inspection-saved-note">{{ item.note }}</p>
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
          <button type="submit" class="btn primary" :disabled="reading || submitting || uploading">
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
.inspection-progress {
  color: var(--ink-secondary);
  font-size: 12px;
}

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
