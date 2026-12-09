package com.mallpro.tenant;

/**
 * 【第 2 步 · 租户上下文】
 * 任务：用 ThreadLocal 存当前请求的 tenantId，让 Dao 层随时能拿到做数据隔离。
 *   为什么用 ThreadLocal：每个请求占一个线程，存线程里就互不干扰；
 *      但线程池会复用线程，所以请求结束必须 clear，否则串数据。
 * 注意 isPlatform 里比较 Long 用 == 0L 会拆箱成基本类型比较（这里值小在缓存范围内没问题），
 * 更严谨写法是 Long.valueOf(0).equals(id)，你可以想想区别。
 */

public class TenantContext {
    private static final ThreadLocal<Long> TENANT_ID = new ThreadLocal<>();
    public static void set(Long tenantId){
        TENANT_ID.set(tenantId);
    }//TENANT_ID.set(...)
    public static Long get(){
        return TENANT_ID.get();
    }//TENANT_ID.get()
    public static void clear(){
        TENANT_ID.remove();
    }//TENANT_ID.remove()（请求结束必调！）
    //值非 null 且 == 0L（运营平台可跨租户）
    public static boolean isPlatform(){
        Long id =  TENANT_ID.get();
        return id != null && id == 0L;
    }
}
