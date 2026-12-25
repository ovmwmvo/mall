// 【第①步 · 契约显式化】全部 serviceCode 常量（前端侧）
//
// 和后端 ServiceCodes.java 一一对应，54 个，分组也一致。
// 各 api/*.js 从这儿引用常量，不再写裸字符串——
// 拼错常量名 = 运行时 undefined = 立刻发现，比拼错字符串（静默 404）好排查。
//
// 用 Object.freeze 冻结，防止意外改写（Java 类比：static final）。
export const CODES = Object.freeze({
  // ===== auth（6 个，点号）=====
  AUTH_LOGIN: 'auth.login',
  AUTH_WHOAMI: 'auth.whoami',
  AUTH_LOGOUT: 'auth.logout',
  AUTH_REFRESH: 'auth.refresh',
  AUTH_CAPTCHA: 'auth.captcha',
  AUTH_CHANGE_PASSWORD: 'auth.changePassword',

  // ===== member（C 端业主，6 个，点号）=====
  MEMBER_LOGIN: 'member.login',
  MEMBER_REGISTER: 'member.register',
  MEMBER_LOGOUT: 'member.logout',
  MEMBER_REFRESH: 'member.refresh',
  MEMBER_CAPTCHA: 'member.captcha',
  MEMBER_CHANGE_PASSWORD: 'member.changePassword',

  // ===== system（9 个）=====
  USER_LIST: 'system:user:list',
  USER_SAVE: 'system:user:save',
  USER_DELETE: 'system:user:delete',
  USER_RESET_PWD: 'system:user:resetPwd',
  ROLE_LIST: 'system:role:list',
  ROLE_SAVE: 'system:role:save',
  ROLE_MENU_IDS: 'system:role:menuIds',
  ROLE_ASSIGN_MENU: 'system:role:assignMenu',
  MENU_LIST: 'system:menu:list',
  MENU_SAVE: 'system:menu:save',
  MENU_DELETE: 'system:menu:delete',
  // 内部调用上下文回显（前置件验证用，前端一般不直接调）
  CONTEXT_ECHO: 'system.context.echo',

  // ===== tenant（平台 admin 租户管理，5 个）=====
  TENANT_LIST: 'tenant:list',
  TENANT_CREATE: 'tenant:create',
  TENANT_UPDATE: 'tenant:update',
  TENANT_ENABLE: 'tenant:enable',
  TENANT_DISABLE: 'tenant:disable',

  // ===== audit（审计日志查询，1 个）=====
  AUDIT_LIST: 'audit:list',

  // ===== address（C 端收货地址，6 个）=====
  ADDRESS_ADD: 'address:add',
  ADDRESS_LIST: 'address:list',
  ADDRESS_DETAIL: 'address:detail',
  ADDRESS_UPDATE: 'address:update',
  ADDRESS_DELETE: 'address:delete',
  ADDRESS_SET_DEFAULT: 'address:setDefault',

  // ===== goods（含后台管理列表与 ES 同步，5 个）=====
  GOODS_LIST: 'goods:list',
  GOODS_ADMIN_LIST: 'goods:adminList',
  GOODS_DETAIL: 'goods:detail',
  GOODS_SAVE: 'goods:save',
  GOODS_SYNC_INDEX: 'goods:syncIndex',

  // ===== cart（4 个）=====
  CART_ADD: 'cart:add',
  CART_LIST: 'cart:list',
  CART_REMOVE: 'cart:remove',
  CART_UPDATE: 'cart:update',

  // ===== order（7 个）=====
  ORDER_CREATE: 'order:create',
  ORDER_LIST: 'order:list',
  ORDER_MERCHANT_LIST: 'order:merchantList',
  ORDER_DETAIL: 'order:detail',
  ORDER_PAY: 'order:pay',
  ORDER_DELIVER: 'order:deliver',
  ORDER_FINISH: 'order:finish',
  ORDER_CANCEL: 'order:cancel',
  ORDER_UPDATE_ADDRESS: 'order:updateAddress',

  // ===== seckill（5 个）=====
  SECKILL_DO: 'seckill:do',
  SECKILL_ACTIVITY: 'seckill:activity',
  SECKILL_WARM_UP: 'seckill:warmUp',
  SECKILL_RECONCILE: 'seckill:reconcile',
  SECKILL_COMPENSATE: 'seckill:compensate',
})
