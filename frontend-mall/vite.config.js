import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 业主端独立应用（5175）。管理后台在 frontend-admin（5174）。
// 两端都只认 Gateway 48080 一个入口，由它按 serviceCode 分流。
// 本地 HTTPS 演练：设 VITE_API_TARGET=https://localhost:8443 就把 /app 打到自签 TLS 的网关；
// 不设则保持原来的 48080 明文入口。secure:false 只对自签证书有意义（http 目标时无影响）。
// 详见 docs/deploy/本地HTTPS演练.md
const apiTarget = process.env.VITE_API_TARGET || 'http://localhost:48080'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5175,            // 业主端开发端口；后台端用 5174
    proxy: {
      // 第 11 期：前端只认 Gateway 一个地址，由它按 serviceCode 分流。
      // 配合 request.js 里的 baseURL: '/app'，写相对路径即可，开发期不跨域
      // 注意：这个代理只在 npm run dev 时存在，上线后由 Nginx 做同样的事
      '/app': {
        target: apiTarget,
        changeOrigin: true,
        secure: false
      }
    }
  }
})
