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

// 后台端守卫：无 token 回登录页。
// 身份隔离已不靠这里——backend AppController 白名单才是真正的边界，
// 而且两端现在是不同 origin（5174 / 5175），localStorage 天然不共享。
router.beforeEach((to, from, next) => {
  if (to.meta.public) { next(); return }
  const token = localStorage.getItem('mall_token')
  if (!token) { next('/login'); return }
  next()
})

export default router
