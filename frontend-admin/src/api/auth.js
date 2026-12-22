import { CODES } from './codes'
import { call } from './request'

// 【第 3 步 · 登录相关 API】
// 任务：把业务动作翻译成 serviceCode 字符串，调用后端命令。
// 这一层很薄，但很重要：组件不直接写 serviceCode，将来后端改命令名只改这里。
// 登录：captchaId / captchaCode 来自验证码接口（auth.captcha）与用户输入
export function login(username,password,captchaId,captchaCode){
  return call(CODES.AUTH_LOGIN,{username, password, captchaId, captchaCode}, 'post')
}

// 图形验证码：返回 { captchaId, image(data:image/svg+xml;base64), expireIn }，一次性（校验后作废）
export function captcha(){return call(CODES.AUTH_CAPTCHA, {}, 'post')}

export function whoami(){return call(CODES.AUTH_WHOAMI)}

// 续期凭证在 httpOnly Cookie 里，浏览器自动携带；前端不再传 refreshToken 参数
export function refreshToken(){return call(CODES.AUTH_REFRESH, {}, 'post')}

// 登出：后端把当前 access 的 jti 写进黑名单、撤销 refresh 并清除 httpOnly Cookie
export function logout(){return call(CODES.AUTH_LOGOUT, {}, 'post')}

// 自助改密：验原密码 → 改密 → 后端撤销全部会话（含 refresh），成功后必须重新登录
export function changePassword(oldPassword, newPassword){
  return call(CODES.AUTH_CHANGE_PASSWORD, { oldPassword, newPassword }, 'post')
}
