package com.mallpro.security;

/**
 * 【第 2 步 · 用户上下文】
 *
 * 任务：用 ThreadLocal 存当前 LoginUser，让 Cmd 层随时能取"是谁在操作"。
 *
 * 提示：
 *   1. private static final ThreadLocal<LoginUser> CURRENT = new ThreadLocal<>();
 *   2. 六个静态方法：
 *        set(LoginUser user)              ->
 *        get()                            ->
 *        getUserId()                      ->
 *        isLogin()                        -> CURRENT.get() != null
 *        hasPermission(String permission) -> 用户不为 null 且 permissions 列表 contains 该权限
 *        clear()                          -> CURRENT.remove()
 *   3. null 判断要层层防：getUserId() 里如果 get() 是 null 直接返回 null，别 NPE。
 *
 * 这个类和 TenantContext 是姊妹类：一个存"谁"，一个存"哪个租户"，
 * 都由 JwtAuthFilter 写入、请求结束时清理。
 */
// TODO: 定义 UserContext
public class UserContext {
    private static final ThreadLocal<LoginUser> CURRENT =  new ThreadLocal<>();

    public static void set(LoginUser user){
        CURRENT.set(user);
    }//CURRENT.set(user)
    public static LoginUser get(){
        return CURRENT.get();
    }//CURRENT.get()
    //get() 不为 null 才取 getId()，否则返回 null
    public static Long getUserId(){
        LoginUser u = CURRENT.get();
        return u == null?null:u.getUserId();
    }
    public static boolean isLogin(){
        return CURRENT.get()!=null;
    }
    public static boolean hasPermission(String permission){
        LoginUser u = CURRENT.get();
        return u != null && u.getPermissions() != null
                && u.getPermissions().contains(permission);
    }

    public static void clear(){
        CURRENT.remove();
    }
}
