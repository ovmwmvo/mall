import { createRouter, createWebHistory } from 'vue-router'
import Layout from '../layout/index.vue'

// 【第 3 步 · 路由表 + 守卫】
//
// 提示：
//   1. routes 数组两条路由：
//      a) { path: '/login', component: () => import('../views/Login.vue'), meta: { public: true } }
//         meta.public 标记"免登录"
//      b) { path: '/', component: Layout, redirect: '/dashboard', children: [...] }
//         子路由：dashboard、system/user、system/role、goods/list、order/list、seckill/config
//         每项写 meta: { title: '标题' }，需要权限的加 permission: 'xxx:list'
//         （权限码和后端 sys_menu 表、layout 菜单要一致）
//      component: () => import(...) 是路由懒加载，访问到才下载
//
//   2. const router = createRouter({ history: createWebHistory(), routes })
//
//   3. 全局守卫：每次跳转前检查 token
//      router.beforeEach((to, from, next) => {
//        const token = localStorage.getItem('mall_token')
//        if (to.meta.public || token) next()
//        else next('/login')
//      })
//      next() 放行，next('/login') 改道
//
// TODO: 写路由表、createRouter、beforeEach
const routes = [
{path: '/login', component:() => import('../views/Login.vue'), meta:{public:true}},
// 【第8期 · 买家前台】一套响应式页面：手机和 PC 都用这套，走 MallLayout
{
    path: '/mall',
    component: () => import('../layout/MallLayout.vue'),
    redirect: '/mall/home',
    children:[
        {path:'home',      component:() => import('../views/mall/Home.vue'),     meta:{title:'商城首页'}},
        {path:'detail/:id',component:() => import('../views/mall/Detail.vue'),   meta:{title:'商品详情'}},
        {path:'cart',      component:() => import('../views/mall/Cart.vue'),     meta:{title:'购物车'}},
        {path:'checkout',  component:() => import('../views/mall/Checkout.vue'), meta:{title:'确认订单'}},
        {path:'orders',    component:() => import('../views/mall/Orders.vue'),   meta:{title:'我的订单'}},
        {path:'address',   component:() => import('../views/mall/Address.vue'),  meta:{title:'收货地址'}},
        {path:'seckill',   component:() => import('../views/mall/Seckill.vue'),  meta:{title:'限时秒杀'}},
    ]},
{
    path: '/',
    component: Layout,
    redirect: '/dashboard',
    children:[
        {path:'dashboard', component:() => import('../views/Dashboard.vue'), meta:{title: '首页'}},
        {path:'system/user',component:() => import('../views/system/User.vue'), meta:{title: '用户管理',permission:'system:user:list'}},
        {path:'system/role',component:() => import('../views/system/Role.vue'), meta:{title: '角色权限',permission:'system:role:list'}},
        {path:'system/tenant',component:() => import('../views/system/Tenant.vue'), meta:{title: '租户管理',permission:'system:tenant:list'}},
        {path:'system/audit',component:() => import('../views/system/Audit.vue'), meta:{title: '审计日志',permission:'system:audit:list'}},
        {path:'goods/list',component:() => import('../views/goods/List.vue'), meta:{title: '商品列表',permission:'goods:list'}},
        {path:'order/list',component:() => import('../views/order/List.vue'), meta:{title: '订单列表',permission:'order:list'}},
        {path:'seckill/config',component:() => import('../views/seckill/Config.vue'), meta:{title: '秒杀配置',permission:'seckill:config:list'}},
    ]}
]

const router = createRouter({history:createWebHistory(),routes})
router.beforeEach((to, from, next) => {
    const token = localStorage.getItem('mall_token');
    if (to.meta.public || token) next()
    else next('/login')
})
export default router