package com.mallpro.security;

import com.mallpro.tenant.ContextPropagation;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 【M2-① 请求签名 + nonce 防重放 · 2026-12-23】（从本体 mall-pro 移植到 learn，两进程各一份）
 *
 * 规范串（与 frontend-admin / frontend-mall 的 src/api/request.js 逐字对齐）：
 *   METHOD + "\n" + URI + "\n" + sortedParams + "\n" + timestamp + "\n" + nonce
 *   sign = lowercase_hex(HMAC-SHA256(key = access token 原文, canonical))
 *
 * 用 access token 当 HMAC key：前端 bundle 不塞静态密钥、每会话不同、服务端零额外状态；
 * 防的是「抓包后改 orderId/price/tenantId 再重放」和「原样重放」。
 *
 * 开关 mall.sign.enabled 默认 false（开发/测试照常用 curl 与既有用例），
 * 生产用 MALL_SIGN_ENABLED=true 打开；前端始终带签名头，后端关时忽略即可。
 *
 * 免签：OPTIONS、/error、非 /app/*、合法内部调用、以及登录/验证码/续期/注册这类
 * 还没有 access token（或 token 已过期）的命令；与 check 顺序一致：
 *   三要素格式 → 时间戳窗口 → nonce 原子去重（fail-closed）→ Bearer token → HMAC 常量时间比较
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class RequestSignFilter extends OncePerRequestFilter {

    public static final String HEADER_SIGN = "X-Mall-Sign";
    public static final String HEADER_TIMESTAMP = "X-Mall-Timestamp";
    public static final String HEADER_NONCE = "X-Mall-Nonce";
    public static final String NONCE_PREFIX = "sign:nonce:";

    private static final String HMAC_ALG = "HmacSHA256";
    private static final String FAIL_BODY = "{\"code\":401,\"msg\":\"请求签名校验失败\",\"data\":null}";

    private final StringRedisTemplate redis;

    @Value("${mall.sign.enabled:false}")
    private boolean enabled;

    @Value("${mall.sign.timestamp-tolerance-ms:300000}")
    private long timestampToleranceMs;

    @Value("${mall.sign.nonce-ttl-seconds:300}")
    private long nonceTtlSeconds;

    @Value("${mall.sign.exclude-codes:auth.login,auth.captcha,auth.refresh,member.login,member.captcha,member.refresh,member.register}")
    private String excludeCodes;

    public RequestSignFilter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (shouldSkip(request)) {
            chain.doFilter(request, response);
            return;
        }

        String sign = request.getHeader(HEADER_SIGN);
        String ts = request.getHeader(HEADER_TIMESTAMP);
        String nonce = request.getHeader(HEADER_NONCE);

        // ① 三要素齐全 + 格式
        if (blank(sign) || blank(ts) || blank(nonce)) {
            fail(response, "缺少签名头，需要 X-Mall-Sign / X-Mall-Timestamp / X-Mall-Nonce");
            return;
        }
        if (!nonce.matches("[A-Za-z0-9_-]{8,64}") || !sign.matches("(?i)[0-9a-f]{64}")) {
            fail(response, "签名或 nonce 格式不合法");
            return;
        }

        // ② 时间戳窗口（±5min，与 nonce TTL 一起构成防重放窗口）
        long timestamp;
        try {
            timestamp = Long.parseLong(ts);
        } catch (NumberFormatException e) {
            fail(response, "时间戳不是数字");
            return;
        }
        if (Math.abs(System.currentTimeMillis() - timestamp) > timestampToleranceMs) {
            fail(response, "请求时间戳超出容忍窗口");
            return;
        }

        // ③ nonce 原子去重，必须早于 HMAC 计算（重放请求不消耗 CPU）。
        //    防重放是安全校验，Redis 不可用时 fail-closed：宁可拒绝，也不能让重放绕过。
        boolean fresh;
        try {
            fresh = Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(
                    NONCE_PREFIX + nonce, "1", Duration.ofSeconds(nonceTtlSeconds)));
        } catch (Exception e) {
            log.warn("[SECURITY_EVENT:SIGN_DEGRADED] 防重放服务不可用，fail-closed：{}", e.getMessage());
            fail(response, "防重放服务暂时不可用");
            return;
        }
        if (!fresh) {
            fail(response, "nonce 已使用，拒绝重放");
            return;
        }

        // ④ 取 access token 作为 HMAC key
        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            fail(response, "缺少 Bearer token");
            return;
        }
        String token = auth.substring(7);

        // ⑤ 规范串 + 常量时间比较
        String canonical = canonical(request, ts, nonce);
        String expected;
        try {
            expected = hmacHex(token, canonical);
        } catch (Exception e) {
            log.error("[SECURITY_EVENT:HMAC_ERROR] HMAC 计算异常", e);
            fail(response, "签名计算失败");
            return;
        }
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                sign.toLowerCase().getBytes(StandardCharsets.UTF_8))) {
            fail(response, "签名不匹配");
            return;
        }

        chain.doFilter(request, response);
    }

    private boolean shouldSkip(HttpServletRequest request) {
        if (!enabled) return true;
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        String uri = request.getRequestURI();
        if (!uri.startsWith("/app/") || "/error".equals(uri)) return true;
        if (Boolean.TRUE.equals(request.getAttribute(ContextPropagation.ATTR_INTERNAL))) return true;
        String code = uri.substring("/app/".length());
        int q = code.indexOf('?');
        if (q >= 0) code = code.substring(0, q);
        Set<String> excludes = Arrays.stream(excludeCodes.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
        return excludes.contains(code);
    }

    /** getParameterMap() 同时含 query 与 application/x-www-form-urlencoded 表单体，与前端 collectParams 对齐。 */
    private String canonical(HttpServletRequest request, String ts, String nonce) {
        Map<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String[]> e : request.getParameterMap().entrySet()) {
            String[] values = e.getValue();
            sorted.put(e.getKey(), values == null || values.length == 0 ? "" : values[0]);
        }
        String params = sorted.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&"));
        return request.getMethod().toUpperCase() + "\n"
                + request.getRequestURI() + "\n"
                + params + "\n"
                + ts + "\n"
                + nonce;
    }

    private String hmacHex(String key, String data) throws Exception {
        Mac mac = Mac.getInstance(HMAC_ALG);
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), HMAC_ALG));
        byte[] bytes = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private void fail(HttpServletResponse response, String detail) throws IOException {
        log.warn("[SECURITY_EVENT:SIGN_FAILED] 请求签名校验失败：{}", detail);
        response.setStatus(401);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE + ";charset=UTF-8");
        response.getWriter().write(FAIL_BODY);   // 固定文案，不回显 canonical / 期望签名 / 参数细节
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
