import { createRouter, createWebHistory } from 'vue-router'
import Layout from '../layout/index.vue'

// 管理后台独立应用：只有后台路由，没有 /mall 分支。
// C 端业主端已拆到 frontend-mall（5175），两端各自独立部署。
const routes = [
  { path: '/login', component: () => import('../views/Login.vue'), meta: { public: true, title: '登录' } },
  {
    path: '/',
    component: Layout,
    redirect: '/dashboard',
    children: [
      { path: 'dashboard', component: () => import('../views/Dashboard.vue'), meta: { title: '首页' } },
      { path: 'system/user', component: () => import('../views/system/User.vue'), meta: { title: '用户管理', permission: 'system:user:list' } },
      { path: 'system/role', component: () => import('../views/system/Role.vue'), meta: { title: '角色权限', permission: 'system:role:list' } },
      { path: 'system/menu', component: () => import('../views/system/Menu.vue'), meta: { title: '菜单管理', permission: 'system:menu:list' } },
      { path: 'system/tenant', component: () => import('../views/system/Tenant.vue'), meta: { title: '租户管理', permission: 'system:tenant:list' } },
      { path: 'system/audit', component: () => import('../views/system/Audit.vue'), meta: { title: '审计日志', permission: 'system:audit:list' } },
      { path: 'goods/list', component: () => import('../views/goods/List.vue'), meta: { title: '商品列表', permission: 'goods:list' } },
      { path: 'order/list', component: () => import('../views/order/List.vue'), meta: { title: '订单列表', permission: 'order:list' } },
      { path: 'seckill/config', component: () => import('../views/seckill/Config.vue'), meta: { title: '秒杀配置', permission: 'seckill:config:list' } },
    ]
  }
]

const router = createRouter({ history: createWebHistory(), routes })


// 解析 JWT payload（只读，不验签）：base64url → UTF-8 JSON。
// 前端校验只是体验优化（过期 token 不再白渲染页面），真正的边界始终是后端。
function parseJwtPayload(token) {
  try {
    const part = token.split('.')[1]
    if (!part) return null
    const b64 = part.replace(/-/g, '+').replace(/_/g, '/')
    const padded = b64 + '='.repeat((4 - (b64.length % 4)) % 4)
    const bin = atob(padded)
    const bytes = Uint8Array.from(bin, c => c.charCodeAt(0))
    return JSON.parse(new TextDecoder('utf-8').decode(bytes))
  } catch (e) {
    return null
  }
}

function clearLocalAuth() {
  localStorage.removeItem('mall_token')
  localStorage.removeItem('mall_refresh_token')
  localStorage.removeItem('mall_user')
  localStorage.removeItem('mall_user_type')
}

// token 是否「可用」：格式可解析 + 未过期 + 身份匹配（后台端拒绝 member，业主端要求 member）
function tokenUsable(token, expectMember) {
  const payload = token ? parseJwtPayload(token) : null
  if (!payload || !payload.exp || payload.exp * 1000 <= Date.now()) return false
  return expectMember ? payload.userType === 'member' : payload.userType !== 'member'
}

// 后台端守卫：无 token / token 已过期 / 格式坏了 / 拿的是业主 token → 清本地并回登录页。
// 身份隔离不靠这里——backend AppController 白名单才是真正的边界，
// 两端也是不同 origin（5174 / 5175），localStorage 天然不共享；这里拒绝业主 token 只是多加一层。
// 注意：被后端撤销（登出/禁用/改角色）但尚未过期的 token 仍能通过本守卫，
// 下一个接口会返回 401，由 api/request.js 拦截器清登录态并跳登录页。
router.beforeEach((to, from, next) => {
  if (to.meta.public) { next(); return }
  // 双 token：access 有效 → 放行；access 过期但 refresh 仍有效 → 也放行，
  // 页面首个接口会 401，由 api/request.js 拦截器静默续期并重放（用户无感）。
  const accessOk = tokenUsable(localStorage.getItem('mall_token'), false)
  const refreshOk = tokenUsable(localStorage.getItem('mall_refresh_token'), false)
  if (!accessOk && !refreshOk) {
    clearLocalAuth()
    next('/login')
    return
  }
  next()
})

export default router
