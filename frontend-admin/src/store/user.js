import { defineStore } from 'pinia'
import { login, whoami, logout as logoutApi } from '../api/auth'
import { setMustChangePassword } from './sessionFlags'

// 【第 3 步 · 用户状态管理】
// 任务：管登录态这一件事——state（数据）+ actions（改数据的方法）

export const useUserStore = defineStore('user', {
    state: () =>({
        token: localStorage.getItem('mall_token')||'',  // 从本地读，刷新不丢登录
        info:null
    }),
    actions: {
        async login(username, password, captchaId = '', captchaCode = '') {
            const data = await login(username, password, captchaId, captchaCode)    //调 api/auth.js
            this.token = data.token
            //注意：await 等接口返回；this 就是 state；字段对应后端 LoginCmd 返回的 6 个值
            this.info = {userId:data.userId,tenantId:data.tenantId,nickname:data.nickname,
            permissions:data.permissions ||[],roles:data.roles||[]}
            localStorage.setItem('mall_token',data.token)
            localStorage.setItem('mall_refresh_token',data.refreshToken || '')   // 双 token：续期用
            localStorage.setItem('mall_user',JSON.stringify(this.info))
            // 【默认口令强制修改】后端判定后写会话标记，布局据此弹不可关闭的改密框
            setMustChangePassword(data.mustChangePassword)
            return data
        },

        //刷新页面时恢复身份
        async restore(){
          const cached = localStorage.getItem('mall_user')
          if (cached) this.info = JSON.parse(cached)    //先读缓存秒开
          if(this.token){ //用 try/catch 包住 whoami（拦截器已处理错误）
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
        //权限判定唯一入口
        hasPermission(perm){
            if(!this.info) return false
            return this.info.roles.includes('super_admin')||this.info.permissions.includes(perm)
        },
        // 只清本地登录态（不改后端）：改密成功后会话已被后端撤销，不需要再调登出
        clearLocal() {
            this.token = ''
            this.info = null
            localStorage.removeItem('mall_token')
            localStorage.removeItem('mall_refresh_token')
            localStorage.removeItem('mall_user')
            // 三端隔离：退出必须清身份标记，否则业主退出后登后台会被路由守卫仍当业主
            localStorage.removeItem('mall_user_type')
            setMustChangePassword(false)   // 清内存标记（本地已清，不会写回幽灵缓存）
        },
        //退出：先通知后端把当前 token 拉黑（旧 token 立刻失效），失败也照样清本地
        async logout() {
            try { await logoutApi() } catch (e) { /* token 已过期/已失效时也无需卡住退出 */ }
            this.clearLocal()
        }

    }
})
