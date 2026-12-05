import { defineStore } from 'pinia'
import { login, whoami } from '../api/auth'

// 【第 3 步 · 用户状态管理】
//
// 任务：管登录态这一件事——state（数据）+ actions（改数据的方法）。
//
// 提示：
//   1. export const useUserStore = defineStore('user', {
//        state: () => ({
//          token: localStorage.getItem('mall_token') || '',   // 从本地读，刷新不丢登录
//          info: null
//        }),
//        actions: { ... }
//      })
//
//   2. actions 四个方法：
//      a) async login(username, password)：
//           const data = await login(username, password)   -- 调 api/auth.js
//           this.token = data.token; this.info = { userId:..., tenantId:..., nickname:...,
//             permissions: data.permissions || [], roles: data.roles || [] }
//           localStorage.setItem('mall_token', this.token)
//           localStorage.setItem('mall_user', JSON.stringify(this.info))
//           return data
//         注意：await 等接口返回；this 就是 state；字段对应后端 LoginCmd 返回的 6 个值
//
//      b) async restore()：刷新页面时恢复身份
//           const cached = localStorage.getItem('mall_user')
//           if (cached) this.info = JSON.parse(cached)   -- 先读缓存秒开
//           if (this.token) { const data = await whoami(); this.info = {...this.info, ...} }
//           用 try/catch 包住 whoami（拦截器已处理错误）
//
//      c) hasPermission(perm)：权限判定唯一入口
//           if (!this.info) return false
//           return this.info.roles.includes('super_admin') || this.info.permissions.includes(perm)
//
//      d) logout()：清 state + 清本地存储
//
// TODO: 写这个 store
export const useUserStore = defineStore('user', {
    state: () =>({
        token: localStorage.getItem('mall_token')||'',
        info:null
    }),
    actions: {
        async login(username, password) {
            const data = await login(username, password)
            this.token = data.token
            this.info = {userId:data.userId,tenantId:data.tenantId,nickname:data.nickname,
            permissions:data.permissions ||[],roles:data.roles||[]}
            localStorage.setItem('mall_token',data.token)
            localStorage.setItem('mall_user',JSON.stringify(this.info))
            return data
        },
        async restore(){
          const cached = localStorage.getItem('mall_user')
          if (cached) this.info = JSON.parse(cached)
          if(this.token){
              try{
              const data = await whoami();
              this.info = {
                  ...this.info,
                  userId: data.userId,
                  tenantId: data.tenantId,
                  username: data.username,
              }
              }catch(err){
                  console.log(err)}
          }
        },
        hasPermission(perm){
            if(!this.info) return false
            return this.info.roles.includes('super_admin')||this.info.permissions.includes(perm)
        },
        logout() {
            localStorage.removeItem('mall_token')
            localStorage.removeItem('mall_user')
            // 三端隔离：退出必须清身份标记，否则业主退出后登后台会被路由守卫仍当业主
            localStorage.removeItem('mall_user_type')
        }

    }
})
