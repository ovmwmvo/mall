package com.mallpro.cmd;

import com.mallpro.common.BizException;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;

import java.util.Map;

/**
 * 【第 2 步 · 命令基类】
 *
 * 任务：所有 Cmd 的抽象父类，放公共的校验工具方法（子类直接调用）。
 *
 * 提示：
 *   1. public abstract class BaseCmd implements Cmd
 *      （实现 Cmd 接口但不实现方法，留给具体命令类）
 *   2. 三个 protected 工具方法（protected = 子类可用，外部不可见）：
 *        require(params, key)      -- 参数不存在或空白 → throw new BizException("缺少参数：" + key)
 *        requireLong(params, key)  -- 先 require，再 Long.parseLong；解析失败 → throw BizException(key + " 必须是数字")，成功返回 long
 *        requireLogin()            -- !UserContext.isLogin() → throw new BizException(401, "请先登录")
 *   3. String.isBlank() 是 JDK 11+ 的方法，判断空白串（比 isEmpty 更严）。
 *
 * 为什么放基类：每个命令都要校验参数、都要查登录态，抽到基类写一次，
 * 子类 validate() 里一句话 require(params, "username") 就够了。
 */
// TODO: 定义 BaseCmd，实现 Cmd 接口，写三个 protected 工具方法
public abstract class BaseCmd implements Cmd {
    protected void require(Map<String,String>params,String key){
        if(params.get(key) == null){
            throw new BizException("缺少参数："+ key);
        }
    }
    protected long requireLong(Map<String,String>params,String key){
        require(params,key);
        try{
            return Long.parseLong(params.get(key));
        }catch (NumberFormatException e){
            throw new BizException(key+" 必须是数字");
        }

    }
    protected void requireLogin(){
        if (!UserContext.isLogin()){
            throw new BizException(401,"请先登录");
        }
    }

    /** 当前用户的类型：admin（后台，含 null 兼容）或 member（C 端业主）。 */
    protected String userType() {
        if (!UserContext.isLogin()) return "admin";
        String type = UserContext.get().getUserType();
        return (type == null || type.isBlank()) ? "admin" : type;
    }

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
