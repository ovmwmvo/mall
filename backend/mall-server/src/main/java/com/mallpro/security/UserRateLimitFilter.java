package com.mallpro.security;

import com.mallpro.common.ClientIpContext;
import com.mallpro.service.RateLimitService;
import com.mallpro.tenant.ContextPropagation;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 【M2-③ 用户维度限流 · 2026-12-23】（两进程各一份，挂在 SecurityFilterChain 最前）
 *
 * 按「用户 + 命令」维度做 Redis Lua 令牌桶限流（复用第 6 期 RateLimitService / ratelimit.lua，
 * 补了桶 TTL 防冷 key 常驻）：
 *   rate:user:{userId}:{serviceCode}          —— 已登录：按人限，换设备/换 IP 都共享同一桶
 *   rate:user:anon-{ip}:{serviceCode}         —— 未登录或 token 无效：按来源 IP 归桶，
 *                                                不把所有匿名请求塞进同一个桶里互相牵连
 *
 * 为什么放在 Filter 而不是 AppController：
 *   1) 洪水请求用一次 Lua 判断就挡掉，不消耗 HMAC 验签与 JWT 查库/Redis 复核的 CPU；
 *   2) 与 RequestSignFilter 同构、两进程行为一致，Cmd 层零改动。
 * 因为排在 JwtAuthFilter 之前，读不到 UserContext，所以从 Authorization 头轻量解析 JWT
 * 取 userId（只验签名与过期，不查库；解析失败按匿名处理，后续 JWT 过滤器会正常 401）。
 *
 * 顺序（SecurityConfig 中 addFilterBefore 后添加者更靠前）：
 *   UserRateLimitFilter → RequestSignFilter → JwtAuthFilter → AppController
 *
 * 策略：限流是防护组件，Redis 抖动时 fail-open（放行 + warn），避免冷启动空闲连接失效把全站打成 500；
 * 防重放（RequestSignFilter）才是 fail-closed。开关 mall.ratelimit.user.enabled 默认开，
 * 压测可用 MALL_USER_RATE_LIMIT_ENABLED=false 关闭。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class UserRateLimitFilter extends OncePerRequestFilter {

    public static final String PREFIX = "rate:user:";
    private static final Set<String> SKIP_CODES = Set.of("auth.login", "member.login",
            "auth.captcha", "member.captcha", "auth.refresh", "member.refresh");
    private static final String REJECT_BODY =
            "{\"code\":429,\"msg\":\"请求过于频繁，请稍后再试\",\"data\":null}";

    private final RateLimitService rateLimitService;
    private final JwtUtil jwtUtil;

    @Value("${mall.ratelimit.user.enabled:true}")
    private boolean enabled;

    /** 桶容量（允许短时突发）。 */
    @Value("${mall.ratelimit.user.capacity:120}")
    private int capacity;

    /** 每秒补充令牌数（稳态速率）。 */
    @Value("${mall.ratelimit.user.refill-per-second:40}")
    private double refillPerSecond;

    /** 桶空闲多久自动过期，防冷 key 常驻 Redis。 */
    @Value("${mall.ratelimit.user.bucket-ttl-seconds:3600}")
    private long bucketTtlSeconds;

    public UserRateLimitFilter(RateLimitService rateLimitService, JwtUtil jwtUtil) {
        this.rateLimitService = rateLimitService;
        this.jwtUtil = jwtUtil;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!enabled || shouldSkip(request)) {
            chain.doFilter(request, response);
            return;
        }

        String serviceCode = serviceCode(request.getRequestURI());
        String subject = resolveSubject(request);
        String key = PREFIX + subject + ":" + serviceCode;

        boolean allowed;
        try {
            Long result = rateLimitService.tryAcquire(key, capacity, refillPerSecond, bucketTtlSeconds);
            allowed = result != null && result == 1L;
        } catch (Exception e) {
            // fail-open：限流组件故障不能拖垮全站（防重放才是 fail-closed）
            log.warn("用户限流服务不可用，fail-open：{}", e.getMessage());
            chain.doFilter(request, response);
            return;
        }

        if (!allowed) {
            log.warn("用户维度限流命中：key={} uri={}", key, request.getRequestURI());
            response.setStatus(429);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE + ";charset=UTF-8");
            response.getWriter().write(REJECT_BODY);
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean shouldSkip(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        String uri = request.getRequestURI();
        if (!uri.startsWith("/app/") || "/error".equals(uri)) return true;
        if (Boolean.TRUE.equals(request.getAttribute(ContextPropagation.ATTR_INTERNAL))) return true;
        return SKIP_CODES.contains(serviceCode(uri));
    }

    private String serviceCode(String uri) {
        String code = uri.substring("/app/".length());
        int q = code.indexOf('?');
        return q >= 0 ? code.substring(0, q) : code;
    }

    /** 已登录按 userId；无 token / token 无效按来源 IP；登录/验证码/续期已有专用限流，直接跳过。 */
    private String resolveSubject(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            try {
                Claims claims = jwtUtil.parse(header.substring(7));
                Object uid = claims.get("userId");
                if (uid instanceof Number n) {
                    return String.valueOf(n.longValue());
                }
            } catch (Exception ignored) {
                // 解析失败按匿名计，后续 JwtAuthFilter 会正常返回 401
            }
        }
        String ip = ClientIpContext.extract(request.getHeader("X-Forwarded-For"),
                request.getHeader("X-Real-IP"), request.getRemoteAddr());
        String safe = ip == null ? "unknown" : ip.replaceAll("[^A-Za-z0-9._-]", "_");
        return "anon-" + (safe.length() > 64 ? safe.substring(0, 64) : safe);
    }
}
