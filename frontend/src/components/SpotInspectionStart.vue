<script setup lang="ts">
import { computed, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, ApiError, createRequestId, messageFor, type ChecklistTemplate, type ReassignmentTarget, type SpotInspectionRequest, type Store } from '../api'

const props = defineProps<{ accountId: string; stores: Store[]; selectedStoreId: string }>()
const emit = defineEmits<{ started: [] }>()
const router = useRouter()
const dialog = ref<HTMLDialogElement>()
const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
const submitError = ref('')
const storeId = ref('')
const templateId = ref('')
const templates = ref<ChecklistTemplate[]>()
const targets = ref<ReassignmentTarget[]>([])
const target = ref<ReassignmentTarget>()
const unconfirmed = ref<SpotInspectionRequest>()
const template = computed(() => templates.value?.find(item => item.id === templateId.value))
let activeRequest: AbortController | undefined
let disposed = false

async function loadOptions() {
  activeRequest?.abort()
  const request = new AbortController()
  activeRequest = request
  loading.value = true
  loadError.value = ''
  submitError.value = ''
  target.value = undefined
  targets.value = []
  try {
    const [newTemplates, options] = await Promise.all([
      templates.value ?? api.planning(request.signal).then(result => result.templates),
      api.spotInspectionOptions(storeId.value, request.signal),
    ])
    if (!request.signal.aborted) {
      templates.value = newTemplates
      templateId.value ||= newTemplates[0]?.id ?? ''
      targets.value = options.targets
      if (targets.value.length === 1) target.value = targets.value[0]
    }
  } catch (cause) {
    if (!request.signal.aborted) loadError.value = messageFor(cause)
  } finally {
    if (activeRequest === request) {
      activeRequest = undefined
      loading.value = false
    }
  }
}

function open() {
  dialog.value?.showModal()
  if (unconfirmed.value) return
  storeId.value = props.selectedStoreId || props.stores[0]?.id || ''
  templates.value = undefined
  templateId.value = ''
  void loadOptions()
}

async function start() {
  if (saving.value || loading.value || !template.value || !target.value) return
  const input = unconfirmed.value ?? {
    requestId: createRequestId(), storeId: storeId.value, templateId: template.value.id, templateVersion: template.value.version,
    accountId: target.value.accountId, shiftId: target.value.shiftId,
  }
  submitError.value = ''
  saving.value = true
  let sent = false
  try {
    const inspection = await api.startSpotInspection(input, props.accountId, () => { sent = true })
    if (!inspection?.id) throw new Error('缺少专项抽检单号')
    if (disposed) return
    unconfirmed.value = undefined
    dialog.value?.close()
    emit('started')
    await router.push(`/inspections/${encodeURIComponent(inspection.id)}`)
  } catch (cause) {
    if (sent) {
      // 响应丢失时可能已经建单，沿用同一请求 ID 及原字段确认结果。
      const rejected = cause instanceof ApiError && cause.status >= 400 && cause.status < 500 && cause.status !== 408
      const canEdit = rejected && (!unconfirmed.value || (cause.hasResponseMessage && [400, 404, 409].includes(cause.status)))
      unconfirmed.value = canEdit ? undefined : input
    }
    submitError.value = messageFor(cause)
    if (unconfirmed.value) submitError.value += ' 抽检创建结果待确认，请重试打开原单。'
  } finally {
    saving.value = false
  }
}

function preventCancelWhileSaving(event: Event) {
  if (saving.value) event.preventDefault()
}

onUnmounted(() => {
  disposed = true
  activeRequest?.abort()
})
</script>

<template>
  <button class="btn primary" type="button" :disabled="!stores.length" @click="open">发起专项抽检</button>
  <dialog ref="dialog" class="surface spot-dialog" aria-labelledby="spot-dialog-title" @cancel="preventCancelWhileSaving">
    <form @submit.prevent="start">
      <h2 id="spot-dialog-title">发起专项抽检</h2>
      <fieldset :disabled="saving || !!unconfirmed">
        <label for="spot-store">门店</label>
        <select id="spot-store" v-model="storeId" required @change="loadOptions">
          <option v-for="store in stores" :key="store.id" :value="store.id">{{ store.name }}</option>
        </select>
        <template v-if="!loading && !loadError">
          <label for="spot-template">检查模板</label>
          <select id="spot-template" v-model="templateId" required>
            <option v-for="item in templates" :key="item.id" :value="item.id">{{ item.title }} · 第 {{ item.version }} 版</option>
          </select>
          <p v-if="!templates?.length" class="field-hint">请联系总部发布检查模板。</p>
          <label for="spot-target">整改负责人和班次</label>
          <select id="spot-target" v-model="target" required>
            <option v-for="item in targets" :key="`${item.accountId}:${item.shiftId}`" :value="item">{{ item.displayName }} · {{ item.shiftName }}</option>
          </select>
          <p v-if="!targets.length" class="field-hint">此门店暂无可负责整改的店员。</p>
        </template>
      </fieldset>
      <p v-if="loading" class="field-hint" role="status">正在读取抽检选项…</p>
      <div v-if="loadError" class="notice error" role="alert">
        {{ loadError }} <button class="btn" type="button" @click="loadOptions">重新读取</button>
      </div>
      <p v-if="submitError" class="notice error" role="alert">{{ submitError }}</p>
      <div class="spot-actions">
        <button class="btn" type="button" :disabled="saving" @click="dialog?.close()">取消</button>
        <button class="btn primary" type="submit" :disabled="loading || saving || !!loadError || !template || !target">
          {{ saving ? '正在发起…' : unconfirmed ? '重试打开原单' : '创建并开始抽检' }}
        </button>
      </div>
    </form>
  </dialog>
</template>

<style scoped>
.spot-dialog { width: min(450px, calc(100% - 24px)); max-height: calc(100% - 24px); padding: 18px; }
.spot-dialog::backdrop { background: #18212b8c; }
.spot-dialog form, .spot-dialog fieldset { display: grid; gap: 8px; }
.spot-dialog fieldset { min-width: 0; border: 0; margin: 0; padding: 0; }
.spot-dialog h2 { margin: 0 0 6px; font-size: 17px; }
.spot-dialog .notice, .field-hint { margin: 0; }
.field-hint { color: var(--ink-secondary); }
.spot-actions { display: flex; flex-wrap: wrap; justify-content: end; gap: 8px; }
</style>
