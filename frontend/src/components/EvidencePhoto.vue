<script setup lang="ts">
import { ref, watch } from 'vue'
import { attachmentUrl } from '../api'

const props = defineProps<{ attachmentId: string | null; label: string }>()
const unavailable = ref(false)
watch(() => props.attachmentId, () => { unavailable.value = false })
</script>

<template>
  <figure class="evidence-photo">
    <figcaption>{{ label }}</figcaption>
    <a
      v-if="attachmentId && !unavailable"
      :href="attachmentUrl(attachmentId)"
      :aria-label="`在新标签页查看${label}`"
      target="_blank"
      rel="noopener"
    >
      <img :key="attachmentId" :src="attachmentUrl(attachmentId)" :alt="label" loading="lazy" @error="unavailable = true">
    </a>
    <p v-else class="photo-empty">{{ attachmentId ? '照片暂时无法显示' : '暂无照片' }}</p>
  </figure>
</template>

<style scoped>
.evidence-photo { min-width: 0; margin: 0; }
figcaption { margin-bottom: 6px; color: var(--ink-secondary); font-size: 12px; font-weight: 600; }
.evidence-photo a, .photo-empty { display: block; overflow: hidden; border: 1px solid var(--border-subtle); border-radius: var(--radius-sm); }
img { width: 100%; aspect-ratio: 4 / 3; object-fit: contain; background: var(--bg-subtle); }
.photo-empty { margin: 0; padding: 20px 8px; text-align: center; background: var(--bg-subtle); color: var(--ink-secondary); }
</style>
