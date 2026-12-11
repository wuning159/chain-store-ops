<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { api, ApiError, messageFor, type Account, type IssueReport, type ReassignmentTarget, type ReportTargets } from '../api'
import EvidenceUpload from '../components/EvidenceUpload.vue'

const props = defineProps<{ account: Account }>()
const emit = defineEmits<{ changed: [] }>()
const router = useRouter()
const options = ref<ReportTargets>()
const target = ref<ReassignmentTarget>()
const title = ref('')
const area = ref('')
const note = ref('')
const attachmentId = ref<string | null>(null)
const localFile = ref<File | null>(null)
const uploading = ref(false)
const saving = ref(false)
const unconfirmed = ref<IssueReport>()
const locked = computed(() => saving.value || !!unconfirmed.value)
const error = ref('')
const pageRequest = new AbortController()
const requestId = createRequestId()

function createRequestId() {
  if (crypto.randomUUID) return crypto.randomUUID()
  // 局域网 HTTP 下没有 randomUUID，仍可用浏览器安全随机数生成 v4 UUID。
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

async function loadTargets() {
  error.value = ''
  try {
    const result = await api.reportTargets(pageRequest.signal)
    await api.confirmAccount(props.account.id)
    if (pageRequest.signal.aborted) return
    options.value = result
    target.value = result.targets.length === 1 ? result.targets[0] : undefined
  } catch (cause) {
    if (!pageRequest.signal.aborted) error.value = messageFor(cause)
  }
}

async function submit() {
  if (saving.value || uploading.value) return
  error.value = ''
  if (!title.value.trim() || !area.value.trim() || !note.value.trim() || !target.value) {
    error.value = '请填写标题、区域和现场说明，并选择执行班次。'
    return
  }
  if (localFile.value && !attachmentId.value) {
    error.value = '请上传已选照片，或移除后仅用文字上报。'
    return
  }
  const report = unconfirmed.value ?? {
    requestId, title: title.value.trim(), area: area.value.trim(), note: note.value.trim(),
    attachmentId: attachmentId.value, accountId: target.value.accountId, shiftId: target.value.shiftId,
  }
  let sent = false
  saving.value = true
  try {
    const issue = await api.reportIssue(report, props.account.id, () => { sent = true })
    if (!issue?.id) throw new Error('缺少异常单号')
    if (pageRequest.signal.aborted) return
    emit('changed')
    await router.replace('/issues/' + encodeURIComponent(issue.id))
  } catch (cause) {
    if (sent) {
      // 服务端可能已经建单，未获明确答复前保留实际发送的原文与照片 ID。
      const rejected = cause instanceof ApiError && cause.status >= 400 && cause.status < 500 && cause.status !== 408
      // 重试遇到会话或网关拒绝只说明本次未执行，原请求仍要确认。
      const canEdit = rejected && (!unconfirmed.value || (cause.hasResponseMessage && [400, 404, 409].includes(cause.status)))
      unconfirmed.value = canEdit ? undefined : report
    }
    error.value = messageFor(cause)
    if (unconfirmed.value) error.value += ' 上报结果尚未确认，请重试确认原单。如已离开本页，请先到工作台查看是否已建单。'
  } finally {
    saving.value = false
  }
}

onMounted(loadTargets)
onUnmounted(() => pageRequest.abort())
</script>

<template>
  <section>
    <RouterLink class="btn" to="/">← 返回工作台</RouterLink>
    <header class="page-heading"><h1>随手报异常</h1></header>
    <p v-if="error" class="notice error" role="alert">{{ error }}</p>
    <template v-if="!options">
      <button v-if="error" class="btn" type="button" @click="loadTargets">重试</button>
      <p v-else class="surface empty" role="status">正在读取执行班次…</p>
    </template>
    <p v-else-if="!options.targets.length" class="surface empty" role="status">暂无可选的店员和班次，请联系总部配置人员并确认店员已完成首次改密。</p>
    <form v-else class="surface report-form" @submit.prevent="submit">
      <label for="report-title">异常标题</label>
      <input id="report-title" v-model="title" required maxlength="120" :disabled="locked">
      <label for="report-area">发现区域</label>
      <input id="report-area" v-model="area" required maxlength="80" :disabled="locked">
      <label for="report-note">现场说明</label>
      <textarea id="report-note" v-model="note" rows="3" required maxlength="2000" :disabled="locked" />
      <label for="report-target">{{ account.role === 'STAFF' ? '执行班次' : '负责人和班次' }}</label>
      <select id="report-target" v-model="target" required :disabled="locked">
        <option :value="undefined" disabled>请选择</option>
        <option v-for="item in options.targets" :key="JSON.stringify([item.accountId, item.shiftId])" :value="item">
          {{ account.role === 'STAFF' ? item.shiftName : item.displayName + ' · ' + item.shiftName }}
        </option>
      </select>
      <EvidenceUpload v-model="attachmentId" v-model:local-file="localFile" label="现场照片（选填）"
        :account-id="account.id" :store-id="options.storeId" :disabled="locked" @busy="uploading = $event" />
      <button class="btn primary" type="submit" :disabled="saving || uploading">
        {{ saving ? '正在上报…' : unconfirmed ? '重试确认原单' : '提交上报' }}
      </button>
    </form>
  </section>
</template>

<style scoped>
.page-heading { margin-top: 14px; }
.report-form { display: grid; gap: 6px; padding: 16px; }
.report-form label { font-weight: 600; }
.report-form > :is(input, textarea, select, .upload-box) { margin-bottom: 8px; min-width: 0; }
</style>
