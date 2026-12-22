import { defineStore } from 'pinia'
import { memberLogin, memberLogout } from '../api/member'
import { setMustChangePassword } from './sessionFlags'

// 业主端用户状态：只管"我是谁"。
// 与管理后台的区别：不调 whoami（那是 system 域命令，member token 会被 403 拒绝），
// 刷新页面时从 localStorage 缓存恢复身份即可；token 有效性由后端命令校验。
export const useUserStore = defineStore('user', {
    state: () => ({
        token: localStorage.getItem('mall_token') || '',
        info: (() => {
            try { return JSON.parse(localStorage.getItem('mall_user')) || null }
            catch { return null }
        })()
    }),
    actions: {
        async login(username, password, tenantId, captchaId = '', captchaCode = '') {
            const data = await memberLogin(username, password, Number(tenantId), captchaId, captchaCode)
            this.token = data.token
            this.info = {
                userId: data.userId,
                tenantId: data.tenantId,
                nickname: data.nickname || username,
                username,
                roles: [],
                permissions: []
            }
            localStorage.setItem('mall_token', data.token)
            localStorage.setItem('mall_refresh_token', data.refreshToken || '')   // 双 token：续期用
            localStorage.setItem('mall_user', JSON.stringify(this.info))
            localStorage.setItem('mall_user_type', 'member')
            // 【默认口令强制修改】后端判定后写会话标记，布局据此弹不可关闭的改密框
            setMustChangePassword(data.mustChangePassword)
            return data
        },
        // 刷新恢复：只读缓存，不发 whoami（业主 token 无权调 system 域）
        restore() {
            const cached = localStorage.getItem('mall_user')
            if (cached) {
                try { this.info = JSON.parse(cached) } catch { /* 缓存坏了就当游客 */ }
            }
        },
        hasPermission() { return true },  // 业主端没有后台权限码，页面本身不挂 permission meta
        // 只清本地登录态（不改后端）：改密成功后会话已被后端撤销，不需要再调登出
        clearLocal() {
            this.token = ''
            this.info = null
            localStorage.removeItem('mall_token')
            localStorage.removeItem('mall_refresh_token')
            localStorage.removeItem('mall_user')
            localStorage.removeItem('mall_user_type')
            setMustChangePassword(false)   // 清内存标记（本地已清，不会写回幽灵缓存）
        },
        // 退出：先通知后端会员登出（拉黑 token），失败也照样清本地
        async logout() {
            try { await memberLogout() } catch (e) { /* token 已过期/已失效时不阻塞退出 */ }
            this.clearLocal()
        }
    }
})
