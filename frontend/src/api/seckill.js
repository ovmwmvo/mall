import { CODES } from './codes'
import { call } from './request'

// 【第6期 D5 · 秒杀 API】
// 对照后端 @MiniCmd 的 serviceCode：
//   seckill:activity —— 活动详情（价格/库存/倒计时/是否已参与）
//   seckill:warmUp   —— 预热库存到 Redis（练习用，运营按钮）
//   seckill:do       —— 抢购，返回 QUEUED + 订单号（订单异步落库）
//   seckill:reconcile —— 手动对账，排查用
//
// 注意：请求/响应都由 request.js 统一处理：
// 请求拦截器自动带 JWT，响应拦截器拆 R{code,msg,data}，
// 所以这里拿到的直接就是 data，不需要再判 code。

export function getActivity(spuId) {
  return call(CODES.SECKILL_ACTIVITY, { spuId })
}

export function warmUp(spuId) {
  return call(CODES.SECKILL_WARM_UP, { spuId })
}

export function doSeckill(spuId) {
  return call(CODES.SECKILL_DO, { spuId }, 'post')
}

export function reconcile(spuId) {
  return call(CODES.SECKILL_RECONCILE, { spuId })
}
