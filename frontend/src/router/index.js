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
        {path:'system/menu',component:() => import('../views/system/Menu.vue'), meta:{title: '菜单管理',permission:'system:menu:list'}},
        {path:'system/tenant',component:() => import('../views/system/Tenant.vue'), meta:{title: '租户管理',permission:'system:tenant:list'}},
        {path:'system/audit',component:() => import('../views/system/Audit.vue'), meta:{title: '审计日志',permission:'system:audit:list'}},
        {path:'goods/list',component:() => import('../views/goods/List.vue'), meta:{title: '商品列表',permission:'goods:list'}},
        {path:'order/list',component:() => import('../views/order/List.vue'), meta:{title: '订单列表',permission:'order:list'}},
        {path:'seckill/config',component:() => import('../views/seckill/Config.vue'), meta:{title: '秒杀配置',permission:'seckill:config:list'}},
    ]}
]

const router = createRouter({history:createWebHistory(),routes})

// 【三端体系收尾 · 前端路由隔离】
// 后端 AppController 已用白名单挡住 member token 调后台命令（403），
// 但前端路由守卫此前只认 mall_token 不认身份：业主手输 /system/user 能渲染后台页面
// （接口会 403，但页面骨架已露）。这里补上前端这一层，后端才是真正的边界。
//
// mall_user_type 由 Login.vue 写入：'member'=业主端，未写/删除=管理后台。
// 规则：
//   1. /login 公开放行
//   2. 无 token 一律回登录页
//   3. member token：只允许 /mall/**，手动跳后台 → 弹回 /mall/home
//      （admin token 保留浏览商城前台的自由，不拦 /mall/**，便于商家看前台）
function currentUserType() {
    return localStorage.getItem('mall_user_type') || 'admin'
}

router.beforeEach((to, from, next) => {
    if (to.meta.public) { next(); return }
    const token = localStorage.getItem('mall_token')
    if (!token) { next('/login'); return }

    const isMember = currentUserType() === 'member'
    const isMall = to.path.startsWith('/mall')
    if (isMember && !isMall) {
        next('/mall/home')   // 业主越界访问后台 → 弹回商城首页
        return
    }
    next()
})
export default router