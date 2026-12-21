import { createRouter, createWebHistory } from 'vue-router'
import MallLayout from '../layout/MallLayout.vue'

// 业主端独立应用：只有商城路由，没有后台 /system/** 等分支。
// 管理后台已拆到 frontend-admin（5174），两端各自独立部署。
const routes = [
  { path: '/', redirect: '/mall/home' },
  { path: '/login', component: () => import('../views/Login.vue'), meta: { public: true, title: '登录' } },
  {
    // 保留 /mall 前缀：页面里已有的 router.push('/mall/xxx') 一行都不用改，
    // 将来若与后台同域部署，也能直接用路径分流（/mall/* → 这个应用）。
    path: '/mall',
    component: MallLayout,
    redirect: '/mall/home',
    children: [
      { path: 'home', component: () => import('../views/mall/Home.vue'), meta: { title: '商城首页' } },
      { path: 'detail/:id', component: () => import('../views/mall/Detail.vue'), meta: { title: '商品详情' } },
      { path: 'cart', component: () => import('../views/mall/Cart.vue'), meta: { title: '购物车' } },
      { path: 'checkout', component: () => import('../views/mall/Checkout.vue'), meta: { title: '确认订单' } },
      { path: 'orders', component: () => import('../views/mall/Orders.vue'), meta: { title: '我的订单' } },
      { path: 'address', component: () => import('../views/mall/Address.vue'), meta: { title: '收货地址' } },
      { path: 'seckill', component: () => import('../views/mall/Seckill.vue'), meta: { title: '限时秒杀' } },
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
  localStorage.removeItem('mall_user')
  localStorage.removeItem('mall_user_type')
}

// 业主端守卫：无 token / token 已过期 / 格式坏了 / 不是业主 token → 清本地并回登录页。
// 后台 token（无 userType 或 userType!=member）不能进业主端：即使绕过也会被后端
// AppController 的 MEMBER_ALLOWED 白名单挡住，这里提前拦掉减少无谓请求。
// 被后端撤销（登出/禁用）但尚未过期的 token 仍会进来，下一接口 401 由 request.js 兜底。
router.beforeEach((to, from, next) => {
  if (to.meta.public) { next(); return }
  const token = localStorage.getItem('mall_token')
  const payload = token ? parseJwtPayload(token) : null
  const valid = payload && payload.exp && payload.exp * 1000 > Date.now()
      && payload.userType === 'member'
  if (!valid) {
    clearLocalAuth()
    next('/login')
    return
  }
  next()
})

export default router
