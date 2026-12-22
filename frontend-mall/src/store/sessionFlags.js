import { reactive } from 'vue'

// 【默认口令强制修改 · 2026-12-22】会话级标记，独立于 pinia store 以免与 request.js 形成循环依赖。
// 登录 / 续期（request.js 的 401 单飞续期）都会拿到后端返回的 mustChangePassword，
// 统一经 setMustChangePassword 写到这里 + localStorage 的 mall_user 缓存，
// 布局据此弹出「不可关闭」的改密对话框；刷新页面时从缓存恢复。
function readFlag() {
  try {
    return !!(JSON.parse(localStorage.getItem('mall_user') || '{}').mustChangePassword)
  } catch { return false }
}

export const sessionFlags = reactive({ mustChangePassword: readFlag() })

export function setMustChangePassword(v) {
  sessionFlags.mustChangePassword = !!v
  const raw = localStorage.getItem('mall_user')
  if (!raw) return   // 已清本地：只清内存标记，别写回一个幽灵缓存
  try {
    const info = JSON.parse(raw)
    info.mustChangePassword = !!v
    localStorage.setItem('mall_user', JSON.stringify(info))
  } catch { /* 缓存坏了不阻塞主流程 */ }
}
