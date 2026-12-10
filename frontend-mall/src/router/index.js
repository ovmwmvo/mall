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

// 业主端守卫：无 token 回登录页。
// 原来的「member token 不许进后台」这层已不需要——后台是独立应用/独立 origin，
// 而且后端 AppController 白名单才是真正的权限边界。
router.beforeEach((to, from, next) => {
  if (to.meta.public) { next(); return }
  const token = localStorage.getItem('mall_token')
  if (!token) { next('/login'); return }
  next()
})

export default router
