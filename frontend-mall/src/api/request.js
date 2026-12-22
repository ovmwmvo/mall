import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from '../router'
import { CODES } from './codes'
import { setMustChangePassword } from '../store/sessionFlags'

// 【第 3 步 · 统一请求管道】★ 前端最值得细读的文件
//
// 四块：创建实例、请求拦截器（带 access token）、响应拦截器（拆 R + 401 自动续期）、call 快捷方法。
//
// 【双 token · 2026-12-21】业主端 access 只有 30 分钟
//   收到 401 时先用 localStorage 的 refreshToken 调 member.refresh 换新的一对，
//   换成功后把原请求带上新 token 重放（业务代码无感）；
//   续期也失败（refresh 过期/已登出/被禁用/权限被撤销）才清本地并跳登录。
//   refresh 用裸 axios 发，不走本实例拦截器，避免 401 → refresh → 401 递归。

const request = axios.create({ baseURL: '/app', timeout: 10000 })

// 并发多个请求同时 401 时只发一次 refresh：其他请求等同同一个 Promise 的结果
let refreshPromise = null
function refreshAccessToken() {
    const refreshToken = localStorage.getItem('mall_refresh_token')
    if (!refreshToken) return Promise.reject(new Error('no refresh token'))
    if (!refreshPromise) {
        refreshPromise = axios
            .post('/app/' + CODES.MEMBER_REFRESH, new URLSearchParams({ refreshToken }))
            .then(res => {
                const body = res.data
                if (body.code !== 200 || !body.data || !body.data.token) throw body
                localStorage.setItem('mall_token', body.data.token)
                if (body.data.refreshToken) {
                    localStorage.setItem('mall_refresh_token', body.data.refreshToken)   // 轮换：旧 refresh 已作废
                }
                // 【默认口令强制修改】续期时后端重查库重判，标记可能变化：
                // 同步会话标记，防止刷新一次就绕过前端的强制改密提示
                setMustChangePassword(body.data.mustChangePassword)
                return body.data.token
            })
            .finally(() => { refreshPromise = null })
    }
    return refreshPromise
}

function clearAuthAndToLogin() {
    localStorage.removeItem('mall_token')
    localStorage.removeItem('mall_refresh_token')
    localStorage.removeItem('mall_user_type')   // 三端隔离：token 失效一并清身份标记
    router.push('/login')
}

//请求拦截器（每个请求发出前自动带上 access token）：
request.interceptors.request.use(config => {
    const token = localStorage.getItem('mall_token')
    if (token) config.headers.Authorization = 'Bearer ' + token
    return config// ← 必须 return，否则请求卡住
})

//响应拦截器（拆后端统一返回 R{code,msg,data}）：
request.interceptors.response.use(res => {
    const body = res.data
    if (body.code === 200) return body.data// 成功：直接给 data
    if (body.code === 401) {
        const config = res.config
        // 只自动续期一次（_retried），且必须有 refreshToken；否则走清登录态
        if (!config._retried && localStorage.getItem('mall_refresh_token')) {
            config._retried = true
            return refreshAccessToken()
                .then(newToken => {
                    config.headers.Authorization = 'Bearer ' + newToken
                    return request(config)   // 带新 token 重放原请求
                })
                .catch(() => {
                    clearAuthAndToLogin()
                    return Promise.reject(body)
                })
        }
        clearAuthAndToLogin()
    }else {
        ElMessage.error(body.msg || '请求失败')
    }return Promise.reject(body)
}, error => {ElMessage.error('网络异常：'+error.message); return Promise.reject(error);})

//call 快捷方法：
export function call(serviceCode, params = {}, method = 'get') {
    if(method == 'post'){
        const body = new URLSearchParams(params)// 表单编码，对应后端 @RequestParam Map
        return request.post('/'+serviceCode,body)
    }return request.get('/'+serviceCode,{params})// { params } 是 ES6 简写
}
