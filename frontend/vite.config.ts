import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
export default defineConfig({
  plugins: [vue()],
  server: { proxy: { '/api': { target: process.env.TASK_DEV_API_TARGET || 'http://127.0.0.1:8080', changeOrigin: false } } },
  build: {
    sourcemap: false,
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (!id.includes('node_modules')) return
          if (id.includes('element-plus') || id.includes('@element-plus')) return 'vendor-element-plus'
          if (id.includes('/vue/') || id.includes('/@vue/') || id.includes('/vue-router/') || id.includes('/pinia/')) return 'vendor-vue'
          if (id.includes('lucide-vue-next')) return 'vendor-icons'
          if (id.includes('/axios/') || id.includes('/qrcode/')) return 'vendor-utils'
        }
      }
    }
  }
})
