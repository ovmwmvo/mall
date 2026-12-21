import { CODES } from './codes'
import { call } from './request'

// 【C 端 · 业主登录/注册】
// 与后台 auth.login 完全独立：查 member_user 表、签带 userType=member 的 token。
// 登录必须带 tenantId（一个手机号在不同小区可以是不同业主）。
// 注意：token 同样存 localStorage 的 mall_token，因为 request.js 拦截器只读这一个 key，
// 买家端页面（/mall/*）才能复用。三端隔离靠后端 JWT 的 userType + 命令白名单。

export function memberLogin(username, password, tenantId) {
  return call(CODES.MEMBER_LOGIN, { username, password, tenantId }, 'post')
}

export function memberRegister(username, password, tenantId, nickname) {
  return call(CODES.MEMBER_REGISTER,
    { username, password, tenantId, nickname }, 'post')
}

// 业主登出：后端把当前 token 的 jti 写进 Redis 黑名单，旧 token 立刻失效
export function memberLogout() {
  return call(CODES.MEMBER_LOGOUT, {}, 'post')
}
