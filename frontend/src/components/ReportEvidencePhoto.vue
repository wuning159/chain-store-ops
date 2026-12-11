<script setup lang="ts">
import { ref } from 'vue'
import { attachmentUrl } from '../api'

defineProps<{ attachmentId?: string | null; label: string }>()
const emit = defineEmits<{ settled: [loaded: boolean] }>()
const failed = ref(false)

function fail() {
  failed.value = true
  emit('settled', false)
}

function loaded(event: Event) {
  if ((event.currentTarget as HTMLImageElement).naturalWidth > 0) emit('settled', true)
  else fail()
}
</script>

<template>
  <figure class="report-photo">
    <figcaption>{{ label }}</figcaption>
    <p v-if="!attachmentId">未上传照片</p>
    <p v-else-if="failed">照片读取失败</p>
    <img v-else :src="attachmentUrl(attachmentId)" :alt="label" loading="eager" @load="loaded" @error="fail">
  </figure>
</template>

<style scoped>
.report-photo { margin: 8px 0 0; break-inside: avoid; }
figcaption { margin-bottom: 4px; font-weight: 650; }
img { max-width: 100%; max-height: 300px; width: auto; height: auto; object-fit: contain; }
p { margin: 0; color: var(--ink-secondary); }
@media print { img { max-height: 65mm; } }
</style>
