import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 开发环境将 /api 代理到 Java 业务后端（context-path=/api）
export default defineConfig({
  plugins: [vue()],
  server: {
    host: true,        // 监听 0.0.0.0，127.0.0.1 与局域网均可访问
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true
      },
      // Agent 对话流直连 AI 微服务（业务操作仍走 /api → Java 后端）
      '/ai': {
        target: 'http://localhost:8000',
        rewrite: (path: string) => path.replace(/^\/ai/, ''),
        changeOrigin: true
      }
    }
  },
  build: {
    // 将体积较大的第三方库拆分为独立 chunk，避免单文件过大、改善首屏加载
    chunkSizeWarningLimit: 1200,
    rollupOptions: {
      output: {
        manualChunks: {
          'echarts': ['echarts'],
          'element-plus': ['element-plus'],
          'vue-vendor': ['vue', 'vue-router']
        }
      }
    }
  }
})