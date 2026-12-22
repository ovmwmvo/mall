import { useUserStore } from '../store/user'

/**
 * 【按钮级权限 · v-permission】（2026-12-22）
 *
 * 后端 @MiniCmd(permission=...) 管"能不能执行"，这里管"看不看得见"，
 * 两侧用同一套权限码（`sys_menu.permission`，登录时随 auth.login 返回）：
 *
 *   v-permission="'system:user:list'"                        无权限则移除元素
 *   v-permission="['system:tenant:create', 'system:tenant:update']"  任一满足即放行
 *   v-permission.disable="'system:audit:list'"              无权限则禁用而非移除（表格内推荐）
 *
 * 只是 UI 层收敛，不是安全边界：绕过页面直接 curl 仍由 AppController 的权限闸门挡。
 * super_admin 在 store.hasPermission 里直通，与后端 roles.contains("super_admin") 口径一致。
 */
function apply(el, binding) {
    const store = useUserStore()
    const value = binding.value
    const perms = Array.isArray(value) ? value : [value]
    const allowed = perms.some(p => p && store.hasPermission(p))
    if (allowed) return

    if (binding.modifiers.disable) {
        el.setAttribute('disabled', 'disabled')
        el.classList.add('is-disabled')
        el.style.pointerEvents = 'none'
        el.style.opacity = '.5'
    } else if (el.parentNode) {
        el.parentNode.removeChild(el)
    }
}

export const permission = { mounted: apply }
export default permission
