import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 管理后台独立应用（5174）。业主端在 frontend-mall（5175）。
// 两端都只认 Gateway 48080 一个入口，由它按 serviceCode 分流。
export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5174,            // 后台端开发端口；业主端用 5175
    proxy: {
      // 第 11 期：前端只认 Gateway 一个地址（48080），由它按 serviceCode 分流。
      // 改之前直连主服务 8089；现在任何服务都不直接对前端暴露。
      // 配合 request.js 里的 baseURL: '/app'，写相对路径即可，开发期不跨域
      // 注意：这个代理只在 npm run dev 时存在，上线后由 Nginx 做同样的事
      '/app': {
        target: 'http://localhost:48080',
        changeOrigin: true
      }
    }
  }
})
