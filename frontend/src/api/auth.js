import { CODES } from './codes'
import { call } from './request'

// 【第 3 步 · 登录相关 API】
// 任务：把业务动作翻译成 serviceCode 字符串，调用后端命令。
//
// 提示：
//   1. login(username, password)：
//        return call('auth.login', { username, password }, 'post')
//      注意第三个参数 'post' 必须传——登录是 POST，走 request.js 里 call 的 if 分支
//   2. whoami()：
//        return call('auth.whoami')
//      不传第三参 → method 默认 'get'；无参数 → params 默认 {}
//
// 这一层很薄，但很重要：组件不直接写 serviceCode，将来后端改命令名只改这里。
//
// TODO: 写 login 和 whoami 两个导出函数
export function login(username,password){
    return call(CODES.AUTH_LOGIN,{username, password}, 'post')
}

export function whoami(){
    return call(CODES.AUTH_WHOAMI)
}
