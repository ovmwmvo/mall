package com.mallpro.cmd;

import com.mallpro.common.BizException;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import com.mallpro.validation.ParamValidator;

import java.util.Map;

/**
 * 【第 2 步 · 命令基类】
 *所有 Cmd 的抽象父类，放公共的校验工具方法（子类直接调用）。
 * 为什么放基类：每个命令都要校验参数、都要查登录态，抽到基类写一次，
 */

// （实现 Cmd 接口但不实现方法，留给具体命令类）
public abstract class BaseCmd implements Cmd {

    /**
     * 【P2 参数校验桥接】把 Map 参数绑到带 jakarta.validation 注解的 Req DTO 并校验。
     * 校验失败抛 BizException(400, 第一条违规文案)，走 AppController 既有的
     * catch + 统一响应，不破坏现有错误处理链路。
     *
     * 为什么放这里：命令是 Spring Bean，可用 @Autowired 拿到 ParamValidator；
     * DTO 放 server 模块，api 模块保持"仅依赖 JDK+Lombok"的契约纯粹性。
     *
     * 用法（子类 validate() 里一行）：
     *   checkBean(params, CartAddReq.class);
     */
    @org.springframework.beans.factory.annotation.Autowired
    protected ParamValidator paramValidator;

    protected <T> T checkBean(Map<String, String> params, Class<T> type) {
        if (paramValidator == null) {
            // 防御：单测里直接 new Cmd 而不走 Spring 容器时，字段不会被注入。
            // 用 new 出来的 ParamValidator + 手动建 Validator 兜底，避免 NPE。
            jakarta.validation.Validator v = jakarta.validation.Validation
                    .buildDefaultValidatorFactory().getValidator();
            return new ParamValidator(v).check(params, type);
        }
        return paramValidator.check(params, type);
    }

    //（protected = 子类可用，外部不可见）

    protected void require(Map<String,String>params,String key){
        if(params.get(key) == null){
            throw new BizException("缺少参数："+ key);
        }//参数不存在或空白 → throw new BizException("缺少参数：" + key)
    }

    protected long requireLong(Map<String,String>params,String key){
        require(params,key);//先 require，再 Long.parseLong；
        try{
            return Long.parseLong(params.get(key));
        }catch (NumberFormatException e){
            throw new BizException(key+" 必须是数字");
        }//解析失败 → throw BizException(key + " 必须是数字")，成功返回 long

    }
    protected void requireLogin(){
        if (!UserContext.isLogin()){
            throw new BizException(401,"请先登录");
        }//!UserContext.isLogin() → throw new BizException(401, "请先登录")
    }

    /** 当前用户的类型：admin（后台，含 null 兼容）或 member（C 端业主）。 */
    protected String userType() {
        if (!UserContext.isLogin()) return "admin";
        String type = UserContext.get().getUserType();
        return (type == null || type.isBlank()) ? "admin" : type;
    }//String.isBlank() 是 JDK 11+ 的方法，判断空白串（比 isEmpty 更严）。

    /** 当前用户是不是 C 端业主。 */
    protected boolean isMember() {
        return "member".equals(userType());
    }

    /**
     * C 端闸门：必须登录且是业主身份。
     * 收货地址等 C 端域命令必须调这个——user_id 指的是 member_user.id，
     * 后台 admin token 混进来就会拿 sys_user.id 当业主 id，读写错行。
     * （AppController 白名单挡的是"member 越权调后台"，这里挡的是反向"admin 混进 C 端"。）
     */
    protected void requireMember() {
        requireLogin();
        if (!isMember()) {
            throw new BizException(403, "请使用业主账号操作");
        }
    }

    /**
     * 平台级操作闸门：必须登录、tenantId=0、且带 super_admin 角色。
     * @MiniCmd(permission=...) 已经挡了一层，这里再做一层防御纵深——
     * 就算将来有人误把租户菜单权限给了商户角色，也改不了租户数据。
     */
    /**
     * 【A01 归属覆盖 · 2026-12-23】租户级对象归属校验：
     * 平台 tenant 0 可跨租户管理；其它租户只能操作本租户对象，查不到统一 404 防枚举。
     * 与「按 id 查对象 → 校验归属」配套使用，避免 updateById/deleteById 成为越权入口。
     */
    protected void requireSameTenant(Long objectTenantId, String notFoundMsg) {
        if (TenantContext.isPlatform()) return;
        Long current = TenantContext.get();
        if (objectTenantId == null || !objectTenantId.equals(current)) {
            throw new BizException(404, notFoundMsg);
        }
    }

    protected void requirePlatformAdmin(){
        requireLogin();
        if (!TenantContext.isPlatform()) {
            throw new BizException(403, "仅运营平台可管理租户");
        }
        java.util.List<String> roles = UserContext.get().getRoles();
        if (roles == null || !roles.contains("super_admin")) {
            throw new BizException(403, "仅超级管理员可管理租户");
        }
    }
}
