import { CODES } from './codes'
import { call } from './request'

// 【C 端 · 业主登录/注册】
// 与后台 auth.login 完全独立：查 member_user 表、签带 userType=member 的 token。
// 登录必须带 tenantId（一个手机号在不同小区可以是不同业主）。
// 注意：token 同样存 localStorage 的 mall_token，因为 request.js 拦截器只读这一个 key，
// 买家端页面（/mall/*）才能复用。三端隔离靠后端 JWT 的 userType + 命令白名单。

// 登录：captchaId / captchaCode 来自验证码接口（member.captcha）与用户输入
export function memberLogin(username, password, tenantId, captchaId, captchaCode) {
  return call(CODES.MEMBER_LOGIN, { username, password, tenantId, captchaId, captchaCode }, 'post')
}

// C 端图形验证码：返回 { captchaId, image(data:image/svg+xml;base64), expireIn }，一次性
export function memberCaptcha() {
  return call(CODES.MEMBER_CAPTCHA, {}, 'post')
}

export function memberRegister(username, password, tenantId, nickname) {
  return call(CODES.MEMBER_REGISTER,
    { username, password, tenantId, nickname }, 'post')
}

// 业主刷新令牌（一般由 request.js 拦截器自动调用）：凭证在 httpOnly Cookie 里，前端不传参
export function memberRefresh() {
  return call(CODES.MEMBER_REFRESH, {}, 'post')
}

// 业主登出：后端拉黑 access、撤销 refresh 并清除 httpOnly Cookie
export function memberLogout() {
  return call(CODES.MEMBER_LOGOUT, {}, 'post')
}

// 业主自助改密：验原密码 → 改密 → 后端撤销全部会话（含 refresh），成功后必须重新登录
export function memberChangePassword(oldPassword, newPassword) {
  return call(CODES.MEMBER_CHANGE_PASSWORD, { oldPassword, newPassword }, 'post')
}
