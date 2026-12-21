import { CODES } from './codes'
import { call } from './request'

// 【第 3 步 · 登录相关 API】
// 任务：把业务动作翻译成 serviceCode 字符串，调用后端命令。
// 这一层很薄，但很重要：组件不直接写 serviceCode，将来后端改命令名只改这里。
export function login(username,password){return call(CODES.AUTH_LOGIN,{username, password}, 'post')}

export function whoami(){return call(CODES.AUTH_WHOAMI)}

export function refreshToken(refreshToken){return call(CODES.AUTH_REFRESH, { refreshToken }, 'post')}

// 登出：后端把当前 access 的 jti 写进黑名单，并撤销 refresh（旧的不再能续期）
export function logout(){
  const rt = localStorage.getItem('mall_refresh_token') || ''
  return call(CODES.AUTH_LOGOUT, { refreshToken: rt }, 'post')
}
