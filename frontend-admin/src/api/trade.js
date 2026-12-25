import { CODES } from './codes'
import { call } from './request'


// 【第5期 · 交易域 API】
// 任务：五个函数，对照后端 @MiniCmd 的 serviceCode：

export function listGoods(params){return call(CODES.GOODS_LIST,params)}
// 后台管理列表：支持 status=1(上架)/0(下架)/all(全部)，买家 goods:list 仍锁死上架
export function listAdminGoods(params){return call(CODES.GOODS_ADMIN_LIST,params)}
// 【ES 搜索 · 商品写入闭环】MySQL 为真相源，写后由 job-server 异步同步 ES
export function saveGoods(params){return call(CODES.GOODS_SAVE,params,'post')}
export function syncGoodsIndex(){return call(CODES.GOODS_SYNC_INDEX,{},'post')}
export function addToCart(spuId,quantity){return call(CODES.CART_ADD
    ,{spuId,quantity},'post')}
export function listCart(){return call(CODES.CART_LIST)}
export function createOrder(){return call(CODES.ORDER_CREATE,{},'post')}//注意：无参数也要传 {}
export function listOrder(params){return call(CODES.ORDER_LIST,params)}
// 商家视角：按 tenant_id 查本商户全部订单（含业主下的单）。
// 与 listOrder（按 user_id 查"我下的单"）互补——发货看的是这个列表。
export function listMerchantOrder(params){return call(CODES.ORDER_MERCHANT_LIST,params)}

// 【支付状态机】
// 每个只传订单 id，后端用条件更新做状态流转：
export function payOrder(id){return call(CODES.ORDER_PAY,{id},'post')}
export function deliverOrder(id){return call(CODES.ORDER_DELIVER,{id},'post')}
export function finishOrder(id){return call(CODES.ORDER_FINISH,{id},'post')}
export function cancelOrder(id){return call(CODES.ORDER_CANCEL,{id},'post')}
export function orderDetail(id){return call(CODES.ORDER_DETAIL,{id},'post')}