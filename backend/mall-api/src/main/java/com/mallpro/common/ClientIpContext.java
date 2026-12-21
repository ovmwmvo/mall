package com.mallpro.common;

/**
 * 【客户端 IP 上下文】ThreadLocal 存「当前这次 HTTP 请求的客户端 IP」，供登录限流按 IP 计数。
 *
 * 为什么需要它：
 *   Cmd 的入参只有 Map<String,String>（前端表单参数），没有 HttpServletRequest。
 *   如果让前端在参数里带 ip，等于让攻击者自己填豁免地址。
 *   所以由 AppController（唯一入口）从请求里解析后放进 ThreadLocal，命令层只读不写，
 *   请求结束 finally 里 clear（线程池复用，不清会串请求）。
 *
 * 和 UserContext 的关系：同款 ThreadLocal 模式，只不过 UserContext 由 JwtAuthFilter 写，
 *   这里由 AppController 写（登录是匿名命令，过滤器不碰它）。
 *
 * IP 解析顺序（extract）：
 *   1) X-Forwarded-For 最后一段：网关（Spring Cloud Gateway 默认开启 x-forwarded）会把
 *      真实对端地址追加到末尾；客户端自己伪造的前缀会被忽略，取最后一段才不可伪造。
 *   2) X-Real-IP：某些反代只设这个头。
 *   3) remoteAddr：直连（如本地压测/单元测试没有 header）。
 *   注：后端端口（8089/8090）本就不应直接暴露公网，直连伪造 header 的前提是能直连；
 *   部署上靠网络策略挡直连（见 docs/deploy/STARTUP.md）。
 *
 * 放在 mall-api 公共模块：两个进程用同一份解析规则，防止一边取第一段一边取最后一段。
 */
public final class ClientIpContext {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private ClientIpContext() {}

    public static void set(String ip) {
        CURRENT.set(ip);
    }

    /** 当前请求的客户端 IP；非 HTTP 入口（单元测试直接调 Cmd）时为 null。 */
    public static String get() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }

    /**
     * 从请求头 / 对端地址解析客户端 IP。纯字符串处理，不依赖 servlet-api（mall-api 模块很薄）。
     * @return 解析出的 IP；全都为空时返回 null
     */
    public static String extract(String xForwardedFor, String xRealIp, String remoteAddr) {
        if (xForwardedFor != null && !xForwardedFor.isBlank()) {
            String[] parts = xForwardedFor.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String p = parts[i].trim();
                if (!p.isEmpty()) return p;
            }
        }
        if (xRealIp != null && !xRealIp.isBlank()) {
            return xRealIp.trim();
        }
        if (remoteAddr != null && !remoteAddr.isBlank()) {
            return remoteAddr.trim();
        }
        return null;
    }
}
