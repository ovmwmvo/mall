import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from '../router'

// 【第 3 步 · 统一请求管道】★ 前端最值得细读的文件
//
// 任务：四块——创建实例、请求拦截器（带 JWT）、响应拦截器（拆 R）、call 快捷方法。
//
// 提示：
//   1. const request = axios.create({ baseURL: '/app', timeout: 10000 })
//      baseURL 让 call('goods/list') 实际请求 /app/goods/list（Vite 代理转 8089）
//
//   2. 请求拦截器（每个请求发出前自动带上 token）：
//      request.interceptors.request.use(config => {
//        const token = localStorage.getItem('mall_token')
//        if (token) config.headers.Authorization = 'Bearer ' + token
//        return config          // ← 必须 return，否则请求卡住
//      })
//      config => {...} 是箭头函数（= Java lambda），config 由 axios 自动传入
//
//   3. 响应拦截器（拆后端统一返回 R{code,msg,data}）：
//      request.interceptors.response.use(res => {
//        const body = res.data
//        if (body.code === 200) return body.data        // 成功：直接给 data
//        if (body.code === 401) { 清 token; router.push('/login') }
//        else ElMessage.error(body.msg || '请求失败')
//        return Promise.reject(body)
//      }, err => { ElMessage.error('网络异常：' + err.message); return Promise.reject(err) })
//
//   4. call 快捷方法：
//      export function call(serviceCode, params = {}, method = 'get') {
//        if (method === 'post') {
//          const body = new URLSearchParams(params)   // 表单编码，对应后端 @RequestParam Map
//          return request.post('/' + serviceCode, body)
//        }
//        return request.get('/' + serviceCode, { params })  // { params } 是 ES6 简写
//      }
//      method = 'get' 是默认值不是固定值：传了 'post' 才进 if 分支
//
// TODO: 按上面四块写代码
const request = axios.create({ baseURL: '/app', timeout: 10000 })
request.interceptors.request.use(config => {
    const token = localStorage.getItem('mall_token')
    if (token) config.headers.Authorization = 'Bearer ' + token
    return config
})

request.interceptors.response.use(res => {
    const body = res.data
    if (body.code === 200) return body.data
    if (body.code === 401) {
        localStorage.removeItem('mall_token')
        localStorage.removeItem('mall_user_type')   // 三端隔离：token 失效一并清身份标记
        router.push('/login')
    }else {
        ElMessage.error(body.msg || '请求失败')
    }return Promise.reject(body)
}, error => {ElMessage.error('网络异常：'+error.message); return Promise.reject(error);})

export function call(serviceCode,params = {}, method = 'get') {
    if(method == 'post'){
        const body = new URLSearchParams(params)
        return request.post('/'+serviceCode,body)
    }return request.get('/'+serviceCode,{params})
}