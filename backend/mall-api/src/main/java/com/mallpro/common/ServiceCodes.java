package com.mallpro.common;

/**
 * 【第①步 · 契约显式化】全部 serviceCode 常量（后端侧）
 * 为什么要有这个类：
 *   serviceCode 是前后端唯一的契约。过去散落在 @MiniCmd 注解里当裸字符串，
 *   拼错了（assginMenu / finsh / cart:createOrder）编译不报错，运行时 404。
 *   集中成常量后，虽然 Java 注解里拼错仍可能，但至少：
 *     ① IDE 自动补全 + 全局一处定义，拼错概率大降；
 *     ② 前端 codes.js 按同样的结构定义，两边可逐一对照。
 * 分组按 cmd/ 的域分包：auth / system / goods / cart / order / seckill。
 * 和 @MiniCmd 注解一一对应（新增命令必须同时在这里登记，前端 codes.js 同步）。
 */
public final class ServiceCodes {

    private ServiceCodes() {}   // 工具类，禁止实例化

    // ===== auth（登录态，6 个，注意用点号不是冒号）=====
    public static final String AUTH_LOGIN = "auth.login";
    public static final String AUTH_WHOAMI = "auth.whoami";
    /** 登出：把当前 token 的 jti 写入 Redis 黑名单，TTL=剩余有效期；并撤销 refresh 令牌 */
    public static final String AUTH_LOGOUT = "auth.logout";
    /** 刷新：用一次性 refresh 令牌换新 access + 新 refresh（双 token 轮换；匿名可调，凭 refreshToken 校验） */
    public static final String AUTH_REFRESH = "auth.refresh";
    /** 后台登录图形验证码：返回 { captchaId, image, expireIn }，匿名可调 */
    public static final String AUTH_CAPTCHA = "auth.captcha";
    /** 后台自助改密：校验原密码 → 改 BCrypt → revokeAll 撤销全部会话（含 refresh），需重新登录 */
    public static final String AUTH_CHANGE_PASSWORD = "auth.changePassword";

    // ===== member（C 端业主，6 个，点号）=====
    public static final String MEMBER_LOGIN = "member.login";
    public static final String MEMBER_REGISTER = "member.register";
    /** C 端业主登出：同 auth.logout，但签发的 userType=member */
    public static final String MEMBER_LOGOUT = "member.logout";
    /** C 端刷新：同 auth.refresh，只接受 userType=member 的 refresh 令牌 */
    public static final String MEMBER_REFRESH = "member.refresh";
    /** C 端登录图形验证码：同 auth.captcha */
    public static final String MEMBER_CAPTCHA = "member.captcha";
    /** C 端业主自助改密：同 auth.changePassword，只接受 member token */
    public static final String MEMBER_CHANGE_PASSWORD = "member.changePassword";

    // ===== system（用户/角色/菜单，9 个）=====
    public static final String SYSTEM_USER_LIST = "system:user:list";
    public static final String SYSTEM_USER_SAVE = "system:user:save";
    public static final String SYSTEM_USER_DELETE = "system:user:delete";
    public static final String SYSTEM_USER_RESET_PWD = "system:user:resetPwd";
    public static final String SYSTEM_ROLE_LIST = "system:role:list";
    public static final String SYSTEM_ROLE_SAVE = "system:role:save";
    public static final String SYSTEM_ROLE_MENU_IDS = "system:role:menuIds";
    public static final String SYSTEM_ROLE_ASSIGN_MENU = "system:role:assignMenu";
    public static final String SYSTEM_MENU_LIST = "system:menu:list";
    public static final String SYSTEM_MENU_SAVE = "system:menu:save";
    public static final String SYSTEM_MENU_DELETE = "system:menu:delete";
    /** 内部调用上下文回显（三驾马车前置件验证用，无 permission 声明） */
    public static final String SYSTEM_CONTEXT_ECHO = "system.context.echo";
    /**
     * 内部调用：按 userId 查 sys_user 当前是否可用（status=1 且未删除）。
     * 供 mall-server 校验打过来的 admin token（真分库后它读不到 mall_system_learn.sys_user）。
     */
    public static final String SYSTEM_INTERNAL_USER_STATE = "system.internal.userState";

    // ===== tenant（平台 admin 租户管理，5 个）=====
    public static final String TENANT_LIST = "tenant:list";
    public static final String TENANT_CREATE = "tenant:create";
    public static final String TENANT_UPDATE = "tenant:update";
    public static final String TENANT_ENABLE = "tenant:enable";
    public static final String TENANT_DISABLE = "tenant:disable";

    // ===== audit（审计日志查询，1 个）=====
    public static final String AUDIT_LIST = "audit:list";

    // ===== address（C 端收货地址，6 个）=====
    public static final String ADDRESS_ADD = "address:add";
    public static final String ADDRESS_LIST = "address:list";
    public static final String ADDRESS_DETAIL = "address:detail";
    public static final String ADDRESS_UPDATE = "address:update";
    public static final String ADDRESS_DELETE = "address:delete";
    public static final String ADDRESS_SET_DEFAULT = "address:setDefault";

    // ===== goods（商品，含 ES 搜索与索引同步，4 个）=====
    public static final String GOODS_LIST = "goods:list";
    /** 后台商品管理列表：支持 status=1/0/all 筛选上架与下架商品；买家 goods:list 仍锁死 status=1 */
    public static final String GOODS_ADMIN_LIST = "goods:adminList";
    public static final String GOODS_DETAIL = "goods:detail";
    /** 新增/更新商品并发送 ES 索引同步事件（写 MySQL 仍是真相源，复用 goods:list 权限码） */
    public static final String GOODS_SAVE = "goods:save";
    /** 手动触发 ES 全量索引重建（复用 goods:list 权限码） */
    public static final String GOODS_SYNC_INDEX = "goods:syncIndex";

    // ===== cart（购物车，4 个）=====
    public static final String CART_ADD = "cart:add";
    public static final String CART_LIST = "cart:list";
    public static final String CART_REMOVE = "cart:remove";
    public static final String CART_UPDATE = "cart:update";

    // ===== order（订单，7 个）=====
    public static final String ORDER_CREATE = "order:create";
    public static final String ORDER_LIST = "order:list";
    /** 商家视角：按 tenant_id 查本商户全部订单（含业主下的单）。与 order:list 的 user_id 口径互补。 */
    public static final String ORDER_MERCHANT_LIST = "order:merchantList";
    public static final String ORDER_DETAIL = "order:detail";
    public static final String ORDER_PAY = "order:pay";
    public static final String ORDER_DELIVER = "order:deliver";
    public static final String ORDER_FINISH = "order:finish";
    public static final String ORDER_CANCEL = "order:cancel";
    public static final String ORDER_UPDATE_ADDRESS = "order:updateAddress";

    // ===== seckill（秒杀，5 个）=====
    public static final String SECKILL_DO = "seckill:do";
    public static final String SECKILL_ACTIVITY = "seckill:activity";
    public static final String SECKILL_WARM_UP = "seckill:warmUp";
    public static final String SECKILL_RECONCILE = "seckill:reconcile";
    public static final String SECKILL_COMPENSATE = "seckill:compensate";
}
