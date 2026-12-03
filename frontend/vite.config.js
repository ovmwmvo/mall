import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// Vite 配置 = 前端的"运行时配置"（对照后端的 application.yml）
export default defineConfig({
  plugins: [vue()],        // 让 Vite 能编译 .vue 单文件组件
  server: {
    port: 5174,            // 开发服务器端口（避开原项目的 5173）
    proxy: {
      // 前端所有 /app/xxx 请求 → 转发到后端 8089
      // 配合 request.js 里的 baseURL: '/app'，写相对路径即可，开发期不跨域
      // 注意：这个代理只在 npm run dev 时存在，上线后由 Nginx 做同样的事
      '/app': {
        target: 'http://localhost:8089',
        changeOrigin: true
      }
    }
  }
})
