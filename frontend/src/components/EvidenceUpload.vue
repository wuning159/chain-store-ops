<script setup lang="ts">
import { onBeforeUnmount, ref, useId, watch } from 'vue'
import { api, messageFor } from '../api'
import { prepareEvidencePhoto } from '../photoCompression'
import EvidencePhoto from './EvidencePhoto.vue'

const props = defineProps<{ storeId: string; accountId?: string; disabled?: boolean; label?: string }>()
const current = defineModel<string | null>({ required: true })
const localFile = defineModel<File | null>('localFile')
const emit = defineEmits<{ busy: [value: boolean] }>()
const inputId = useId()
const pending = ref<'prepare' | 'upload' | null>(null)
const error = ref('')
const preview = ref('')
let disposed = false
onBeforeUnmount(() => { disposed = true })

watch(localFile, (file, _, onCleanup) => {
  const url = file ? URL.createObjectURL(file) : ''
  preview.value = url
  if (url) onCleanup(() => URL.revokeObjectURL(url))
}, { immediate: true })

async function choose(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file) await upload(file, true)
}

async function upload(source: File, prepare: boolean) {
  if (pending.value || props.disabled) return
  const retainOnDevice = localFile.value !== undefined
  error.value = ''
  pending.value = prepare ? 'prepare' : 'upload'
  emit('busy', true)
  try {
    let file = source
    if (prepare) {
      try {
        file = await prepareEvidencePhoto(source)
      } catch (cause) {
        error.value = cause instanceof Error ? cause.message : '无法处理这张照片，请重新选取。'
        return
      }
      if (disposed) return
      if (retainOnDevice) {
        // 草稿中的本机文件与附件 ID 必须始终对应同一张照片。
        current.value = null
        localFile.value = file
      }
    }
    if (retainOnDevice && !navigator.onLine) {
      error.value = '当前离线，联网后可上传这张照片。'
      return
    }
    pending.value = 'upload'
    current.value = (await api.upload(props.storeId, file, props.accountId)).id
  } catch (cause) {
    const hint = localFile.value ? ' 可用本机照片重试。' : current.value ? ' 已保留原先选中的照片。' : ''
    error.value = messageFor(cause) + hint
  } finally {
    pending.value = null
    emit('busy', false)
  }
}

function remove() {
  current.value = null
  if (localFile.value !== undefined) localFile.value = null
  error.value = ''
}
</script>

<template>
  <div class="upload-box">
    <label :for="inputId">{{ label || '添加照片' }}</label>
    <input :id="inputId" type="file" accept="image/jpeg,image/png,image/webp" :disabled="disabled || !!pending" @change="choose">
    <p v-if="pending" class="upload-message" role="status">{{ pending === 'prepare' ? '正在处理照片…' : '正在上传照片…' }}</p>
    <p v-if="error" class="notice error" role="alert">{{ error }}</p>
    <div v-if="preview || current" class="upload-preview">
      <figure v-if="preview" class="local-preview">
        <figcaption>{{ current ? '本轮照片 · 未提交' : '照片待上传' }}</figcaption>
        <img :src="preview" alt="本机照片预览">
      </figure>
      <EvidencePhoto v-else :attachment-id="current" label="本轮照片 · 未提交" />
      <div class="photo-actions">
        <button v-if="localFile" class="btn" type="button" :disabled="disabled || !!pending" @click="upload(localFile, false)">
          {{ current ? '重新上传照片' : '上传照片' }}
        </button>
        <button class="btn" type="button" :disabled="disabled || !!pending" @click="remove">移除照片</button>
      </div>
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
.local-preview { margin: 0; }
figcaption { margin-bottom: 6px; color: var(--ink-secondary); font-size: 12px; font-weight: 600; }
.local-preview img { display: block; width: 100%; aspect-ratio: 4 / 3; object-fit: contain; border: 1px solid var(--border-subtle); border-radius: var(--radius-sm); background: var(--bg-subtle); }
.photo-actions { display: flex; flex-wrap: wrap; gap: 8px; }
</style>
