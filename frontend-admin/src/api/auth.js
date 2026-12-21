import { CODES } from './codes'
import { call } from './request'

// 【第 3 步 · 登录相关 API】
// 任务：把业务动作翻译成 serviceCode 字符串，调用后端命令。
// 这一层很薄，但很重要：组件不直接写 serviceCode，将来后端改命令名只改这里。
export function login(username,password){return call(CODES.AUTH_LOGIN,{username, password}, 'post')}

export function whoami(){return call(CODES.AUTH_WHOAMI)}

// 登出：后端把当前 token 的 jti 写进 Redis 黑名单，旧 token 立刻失效
export function logout(){return call(CODES.AUTH_LOGOUT, {}, 'post')}
