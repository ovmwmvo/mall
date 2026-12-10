import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// ⚠️ 已弃用（2026-12-10）：本目录是拆分前的历史单体版，不要启动。
// 后台去 ../frontend-admin/（5174），业主端去 ../frontend-mall/（5175）。
// 下面的 port: 5174 与 frontend-admin 冲突，保留原值只为维持历史快照完整。
// 详见 DEPRECATED.md 与 docs/三端UI拆分说明.md。

// Vite 配置 = 前端的"运行时配置"（对照后端的 application.yml）
export default defineConfig({
  plugins: [vue()],        // 让 Vite 能编译 .vue 单文件组件
  server: {
    port: 5174,            // 开发服务器端口（避开原项目的 5173）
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
