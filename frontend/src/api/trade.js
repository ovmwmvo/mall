import { CODES } from './codes'
import { call } from './request'


// 【第5期 · 交易域 API】
// 任务：五个函数，对照后端 @MiniCmd 的 serviceCode：
//
//   export function listGoods(params) {
//     return call('goods:list', params)                  -- GET 商品列表
//   }
//   export function addToCart(spuId, quantity) {
//     return call('cart:add', { spuId, quantity }, 'post')
//   }
//   export function listCart() {
//     return call('cart:list')
//   }
//   export function createOrder() {
//     return call('order:create', {}, 'post')            -- 注意：无参数也要传 {}
//   }
//   export function listOrders(params) {
//     return call('order:list', params)
//   }
//
// 注意 createOrder：call 第二个参数是 params，不传的话默认 {} 也行，
// 但显式写 {} 更清楚"这个命令不需要参数"。
//
// TODO: 写这五个导出函数
export function listGoods(params){return call(CODES.GOODS_LIST,params)}
export function addToCart(spuId,quantity){return call(CODES.CART_ADD
    ,{spuId,quantity},'post')}
export function listCart(){return call(CODES.CART_LIST)}
export function createOrder(){return call(CODES.ORDER_CREATE,{},'post')}
export function listOrder(params){return call(CODES.ORDER_LIST,params)}

// 【支付状态机 · 四个动作】
// 每个只传订单 id，后端用条件更新做状态流转：
//   export function payOrder(id)     { return call('order:pay',     { id }, 'post') }
//   export function deliverOrder(id) { return call('order:deliver', { id }, 'post') }
//   export function finishOrder(id)  { return call('order:finish',  { id }, 'post') }
//   export function cancelOrder(id)  { return call('order:cancel',  { id }, 'post') }
//
// TODO: 写这四个函数

// 【订单明细】
//   export function orderDetail(id) { return call('order:detail', { id }) }
//
// TODO: 写 orderDetail 函数
export function payOrder(id){return call(CODES.ORDER_PAY,{id},'post')}
export function deliverOrder(id){return call(CODES.ORDER_DELIVER,{id},'post')}
export function finishOrder(id){return call(CODES.ORDER_FINISH,{id},'post')}
export function cancelOrder(id){return call(CODES.ORDER_CANCEL,{id},'post')}
export function orderDetail(id){return call(CODES.ORDER_DETAIL,{id},'post')}