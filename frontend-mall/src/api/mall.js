import { CODES } from './codes'
import { call } from './request'
// 【第8期 · 买家端 API】
//商品列表（分页+搜索）
export function listGoods(params) {return call(CODES.GOODS_LIST, params)}
//加购物车
export function addToCart(spuId,quantity) {return call(CODES.CART_ADD, {spuId,quantity},'post')}
//查购物车
export function listCart(){return call(CODES.CART_LIST)}
//下单
export function createOrder(addressId){
  // addressId 可选：传了后端校验归属并落收货信息快照；不传走老流程
  return call(CODES.ORDER_CREATE,{addressId},'post')}
//支付
export function payOrder(id){return call(CODES.ORDER_PAY,{id},'post')}
//取消订单
export function cancelOrder(id){return call(CODES.ORDER_CANCEL,{id},'post')}
//订单列表
export function listOrders(params){return call(CODES.ORDER_LIST, params)}
//订单明细
export function orderDetail(id){return call(CODES.ORDER_DETAIL,{id},'post')}
//修改地址
export function updateOrderAddress(id, addressId){
  // 改已下单订单的收货地址：后端限定"未发货"（待支付/已支付）才能改
  return call(CODES.ORDER_UPDATE_ADDRESS,{id,addressId},'post')}
//秒杀抢购
export function doSeckill(spuId){return call(CODES.SECKILL_DO,{spuId},'post')}
//秒杀活动
export function getActivity(spuId){return call(CODES.SECKILL_ACTIVITY,{spuId})}
//商品详情
export function getGoods(spuId){return call(CODES.GOODS_DETAIL,{spuId})}
//删购物车项
export function removeFromCart(id){return call(CODES.CART_REMOVE,{id},'post')}
//改数量
export function updateCartQty(id,quantity){return call(CODES.CART_UPDATE, {id,quantity},'post')}













