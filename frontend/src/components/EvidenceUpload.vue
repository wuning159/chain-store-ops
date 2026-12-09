<script setup lang="ts">
import { ref, useId } from 'vue'
import { api, messageFor } from '../api'
import EvidencePhoto from './EvidencePhoto.vue'

const props = defineProps<{ storeId: string; disabled?: boolean; label?: string }>()
const current = defineModel<string | null>({ required: true })
const emit = defineEmits<{ busy: [value: boolean] }>()
const inputId = useId()
const pending = ref(false)
const error = ref('')

async function choose(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || pending.value || props.disabled) return
  error.value = ''
  pending.value = true
  emit('busy', true)
  try {
    current.value = (await api.upload(props.storeId, file)).id
  } catch (cause) {
    error.value = current.value ? `${messageFor(cause)} 已保留原先选中的照片。` : messageFor(cause)
  } finally {
    pending.value = false
    emit('busy', false)
  }
}

function remove() {
  current.value = null
  error.value = ''
}
</script>

<template>
  <div class="upload-box">
    <label :for="inputId">{{ label || '添加照片' }}</label>
    <input :id="inputId" type="file" accept="image/jpeg,image/png,image/webp" :disabled="disabled || pending" @change="choose">
    <p v-if="pending" class="upload-message" role="status">正在上传照片…</p>
    <p v-if="error" class="notice error" role="alert">{{ error }}</p>
    <div v-if="current" class="upload-preview">
      <EvidencePhoto :attachment-id="current" label="本轮照片 · 未提交" />
      <button class="btn remove-photo" type="button" :disabled="disabled || pending" @click="remove">移除照片</button>
    </div>
    <p v-else-if="!pending" class="upload-message">本轮尚未添加照片</p>
  </div>
</template>

<style scoped>
.upload-box { display: grid; gap: 8px; min-width: 0; }
.upload-box label { font-weight: 600; }
input { width: 100%; min-width: 0; max-width: 100%; }
input::file-selector-button { min-height: 38px; padding: 0 12px; margin-right: 8px; border: 1px solid var(--border-strong); border-radius: var(--radius-sm); color: var(--brand-hover); background: var(--bg-surface); cursor: pointer; }
.upload-message { margin: 0; color: var(--ink-secondary); font-size: 12px; }
.upload-preview { display: grid; gap: 8px; max-width: 280px; }
.remove-photo { justify-self: start; }
</style>
