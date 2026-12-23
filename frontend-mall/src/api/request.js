import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from '../router'
import { CODES } from './codes'
import { setMustChangePassword } from '../store/sessionFlags'

// 【第 3 步 · 统一请求管道】★ 前端最值得细读的文件
//
// 四块：创建实例、请求拦截器（带 access token + 签名）、响应拦截器（拆 R + 401 自动续期）、call 快捷方法。
//
// 【双 token · 2026-12-21】业主端 access 只有 30 分钟
//   收到 401 时先用 Cookie 里的 refresh 调 member.refresh 换新的一对，
//   换成功后用「新 token 重算签名」重放原请求（业务代码无感）；
//   续期也失败（refresh 过期/已登出/被禁用/权限被撤销）才清本地并跳登录。
//   refresh 用裸 axios 发，不走本实例拦截器，避免 401 → refresh → 401 递归；
//   Cookie 由浏览器自动带上，前端不再读写 localStorage 的 refresh token。
//
// 【M2-① 请求签名 · 2026-12-23】规范串与后端 RequestSignFilter 逐字对齐：
//   METHOD + "\n" + URI + "\n" + sortedParams + "\n" + timestamp + "\n" + nonce
//   sign = lowercase_hex(HMAC-SHA256(key = access token 原文, canonical))
//   后端 mall.sign.enabled 默认关，生产用 MALL_SIGN_ENABLED=true 打开；前端始终带签名头，关时忽略。

const request = axios.create({ baseURL: '/app', timeout: 10000 })

/** 免签命令：登录/验证码/续期/注册时还没有可用 access token（或已过期） */
const SIGN_SKIP = new Set([
    CODES.AUTH_LOGIN, CODES.AUTH_CAPTCHA, CODES.AUTH_REFRESH,
    CODES.MEMBER_LOGIN, CODES.MEMBER_CAPTCHA, CODES.MEMBER_REFRESH,
    CODES.MEMBER_REGISTER
])

function codeOf(config) {
    const url = (config.url || '').split('?')[0]
    return url.replace(/^\/?app\//, '')
}

/** 收集 query + form 参数（URLSearchParams 与对象都支持），按 key 升序拼 k=v&k=v */
function collectParams(config) {
    const p = {}
    if (config.params && typeof config.params === 'object') {
        for (const k of Object.keys(config.params)) {
            if (config.params[k] !== undefined && config.params[k] !== null) p[k] = String(config.params[k])
        }
    }
    if (config.data instanceof URLSearchParams) {
        config.data.forEach((v, k) => { p[k] = String(v) })
    } else if (config.data && typeof config.data === 'object' && !(config.data instanceof FormData)) {
        for (const k of Object.keys(config.data)) {
            if (config.data[k] !== undefined && config.data[k] !== null) p[k] = String(config.data[k])
        }
    }
    return Object.keys(p).sort().map(k => k + '=' + p[k]).join('&')
}

/** Web Crypto HMAC-SHA256（仅在 HTTPS / localhost 等安全上下文可用） */
async function hmacHex(key, data) {
    const enc = new TextEncoder()
    const cryptoKey = await crypto.subtle.importKey(
        'raw', enc.encode(key), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign'])
    const sig = await crypto.subtle.sign('HMAC', cryptoKey, enc.encode(data))
    return Array.from(new Uint8Array(sig)).map(b => b.toString(16).padStart(2, '0')).join('')
}

function randomId() {
    const bytes = new Uint8Array(16)
    crypto.getRandomValues(bytes)
    return Array.from(bytes).map(b => b.toString(16).padStart(2, '0')).join('')
}

/** 【M2-③ 设备维度限流】浏览器级持久标识；登出/清登录态不删，设备桶跨登录生效 */
function getDeviceId() {
    const key = 'mall_device_id'
    let id = localStorage.getItem(key)
    if (id && /^[A-Za-z0-9_-]{8,64}$/.test(id)) return id
    try {
        id = randomId()
    } catch (e) {
        id = 'dev-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 12)
    }
    localStorage.setItem(key, id)
    return id
}

/** 给请求挂上三要素签名头；401 续期重放时必须用新 token 重新调用本函数 */
async function applySign(config, token) {
    if (!token || SIGN_SKIP.has(codeOf(config))) return config
    const ts = String(Date.now())
    const nonce = randomId()
    const uri = (config.baseURL || '') + (config.url || '').split('?')[0]
    const canonical = [
        (config.method || 'get').toUpperCase(),
        uri,
        collectParams(config),
        ts,
        nonce
    ].join('\n')
    try {
        config.headers['X-Mall-Sign'] = await hmacHex(token, canonical)
        config.headers['X-Mall-Timestamp'] = ts
        config.headers['X-Mall-Nonce'] = nonce
    } catch (e) {
        // 非安全上下文（例如局域网 HTTP 访问）没有 crypto.subtle，明确提示便于排查
        console.error('[mall-pro] 签名失败：需要 HTTPS 或 localhost 安全上下文', e)
    }
    return config
}

// 并发多个请求同时 401 时只发一次 refresh：其他请求等同同一个 Promise 的结果
let refreshPromise = null
function refreshAccessToken() {
    if (!refreshPromise) {
        refreshPromise = axios
            .post('/app/' + CODES.MEMBER_REFRESH)
            .then(res => {
                const body = res.data
                if (body.code !== 200 || !body.data || !body.data.token) throw body
                localStorage.setItem('mall_token', body.data.token)
                // 新 refresh 由后端 Set-Cookie 轮换，前端不再落盘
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
    localStorage.removeItem('mall_refresh_token')   // 清历史遗留
    localStorage.removeItem('mall_user_type')   // 三端隔离：token 失效一并清身份标记
    router.push('/login')
}

//请求拦截器（每个请求发出前自动带上 access token + 签名三要素）：
request.interceptors.request.use(async config => {
    const token = localStorage.getItem('mall_token')
    if (token) config.headers.Authorization = 'Bearer ' + token
    config.headers['X-Device-Id'] = getDeviceId()
    return applySign(config, token)
})

//响应拦截器（拆后端统一返回 R{code,msg,data}）：
request.interceptors.response.use(res => {
    const body = res.data
    if (body.code === 200) return body.data// 成功：直接给 data
    if (body.code === 401) {
        const config = res.config
        // 只自动续期一次（_retried）；Cookie 失效时续期会失败并清登录态
        if (!config._retried) {
            config._retried = true
            return refreshAccessToken()
                .then(newToken => {
                    config.headers.Authorization = 'Bearer ' + newToken
                    return applySign(config, newToken)   // 用新 token 重算签名（HMAC key 变了）
                })
                .then(() => request(config))              // 带新 token + 新签名重放原请求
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
