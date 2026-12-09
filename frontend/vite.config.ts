import vue from '@vitejs/plugin-vue'
import { defineConfig, loadEnv } from 'vite'

export default defineConfig(({ mode }) => {
  const backend = loadEnv(mode, process.cwd(), 'CHAIN_STORE_API_TARGET').CHAIN_STORE_API_TARGET
  const proxy = { '/api': backend || 'http://127.0.0.1:8080' }
  return { plugins: [vue()], server: { proxy }, preview: { proxy } }
})
