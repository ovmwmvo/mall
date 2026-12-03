import { CODES } from './codes'
import { call } from './request'

// 【第8期 · 买家端 API】
// 大部分 serviceCode 已有，几个"缺口"需要后端补（见 TODO 标记）。
//
// 提示：
//   export function listGoods(params) {
//     return call('goods:list', params)                    -- 已有：商品列表（分页+搜索）
//   }
//   export function addToCart(spuId, quantity) {
//     return call('cart:add', { spuId, quantity }, 'post') -- 已有：加购物车
//   }
//   export function listCart() {
//     return call('cart:list')                             -- 已有：查购物车
//   }
//   export function createOrder() {
//     return call('order:create', {}, 'post')              -- 已有：下单
//   }
//   export function payOrder(id) {
//     return call('order:pay', { id }, 'post')              -- 已有：支付
//   }
//   export function listOrders(params) {
//     return call('order:list', params)                    -- 已有：订单列表
//   }
//   export function orderDetail(id) {
//     return call('order:detail', { id })                  -- 已有：订单明细
//   }
//   export function doSeckill(spuId) {
//     return call('seckill:do', { spuId }, 'post')          -- 已有：秒杀抢购
//   }
//   export function getActivity(spuId) {
//     return call('seckill:activity', { spuId })            -- 已有：秒杀活动
//   }
//
// 【需要后端补的缺口】（页面要用到，但后端还没有命令）：
//   export function getGoods(spuId) {
//     return call('goods:detail', { spuId })               -- 商品详情（目前只有列表）
//   }
//   export function removeFromCart(id) {
//     return call('cart:remove', { id }, 'post')            -- 删购物车项
//   }
//   export function updateCartQty(id, quantity) {
//     return call('cart:update', { id, quantity }, 'post')  -- 改数量
//   }
//
// TODO: 写这些导出函数（已有的先写，缺口函数先注释掉等后端补）
export function listGoods(params) {return call(CODES.GOODS_LIST, params)}
export function addToCart(spuId,quantity) {return call(CODES.CART_ADD, {spuId,quantity},'post')}
export function listCart(){return call(CODES.CART_LIST)}
export function createOrder(addressId){
  // addressId 可选：传了后端校验归属并落收货信息快照；不传走老流程
  return call(CODES.ORDER_CREATE,{addressId},'post')}
export function payOrder(id){return call(CODES.ORDER_PAY,{id},'post')}
export function cancelOrder(id){return call(CODES.ORDER_CANCEL,{id},'post')}
export function listOrders(params){return call(CODES.ORDER_LIST, params)}
export function orderDetail(id){return call(CODES.ORDER_DETAIL,{id},'post')}
export function updateOrderAddress(id, addressId){
  // 改已下单订单的收货地址：后端限定"未发货"（待支付/已支付）才能改
  return call(CODES.ORDER_UPDATE_ADDRESS,{id,addressId},'post')}
export function doSeckill(spuId){return call(CODES.SECKILL_DO,{spuId},'post')}
export function getActivity(spuId){return call(CODES.SECKILL_ACTIVITY,{spuId})}

export function getGoods(spuId){return call(CODES.GOODS_DETAIL,{spuId})}
export function removeFromCart(id){return call(CODES.CART_REMOVE,{id},'post')}
export function updateCartQty(id,quantity){return call(CODES.CART_UPDATE, {id,quantity},'post')}













