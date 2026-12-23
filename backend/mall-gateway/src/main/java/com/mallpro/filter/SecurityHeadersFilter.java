package com.mallpro.filter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * 【M2 · HTTPS/HSTS/安全响应头复核】网关统一出口补安全响应头。
 *
 * 为什么放在网关：三个业务服务是 Servlet 栈、两个前端是 Vite，各写一套 Spring Security
 * 头配置既重复又容易漏；对外只有 48080（或 ssl profile 的 8443）一个入口，
 * 在 WebFilter 里统一加，覆盖所有 /app/** 响应与错误响应。
 *
 * HSTS 的开关语义：
 *   - 只在 ssl profile 打开（application-ssl.yml 里 mall.security.hsts.enabled=true），
 *     且请求 scheme / X-Forwarded-Proto 确认为 https 才发 Strict-Transport-Security。
 *   - 明文开发模式绝不发 HSTS，避免浏览器把 localhost:48080 缓存成"必须 HTTPS"导致开发瘫痪。
 *   - includeSubDomains 只在正式域名下有意义；本地演练用自签证书时浏览器会先弹证书告警，
 *     不影响服务端配置正确性。
 *
 * 诚实口径：CSP / X-Frame-Options 这类**文档级**策略真正生效的位置是前端 HTML 页面，
 * 对 XHR 的 JSON 响应头浏览器不会套用 CSP。网关这里加上属于纵深防御与审计可查
 * （curl -I 能看到），正式部署仍应在 nginx / 前端静态站点层配同样的头。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class SecurityHeadersFilter implements WebFilter {

    private static final String CSP = "default-src 'self'; frame-ancestors 'none'; "
            + "base-uri 'self'; form-action 'self'; object-src 'none'";
    private static final String PERMISSIONS_POLICY =
            "geolocation=(), microphone=(), camera=(), payment=(), usb=()";
    private static final String HSTS = "max-age=31536000; includeSubDomains";
    // Spring Framework 7 移除了 HttpHeaders 里这批 deprecated 安全头常量，统一用字面量头名
    private static final String H_X_CONTENT_TYPE_OPTIONS = "X-Content-Type-Options";
    private static final String H_X_FRAME_OPTIONS = "X-Frame-Options";
    private static final String H_REFERRER_POLICY = "Referrer-Policy";
    private static final String H_CSP = "Content-Security-Policy";
    private static final String H_HSTS = "Strict-Transport-Security";
    private static final String H_CACHE_CONTROL = "Cache-Control";
    private static final String H_SERVER = "Server";

    private final boolean hstsEnabled;

    public SecurityHeadersFilter(@Value("${mall.security.hsts.enabled:false}") boolean hstsEnabled) {
        this.hstsEnabled = hstsEnabled;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        HttpHeaders headers = exchange.getResponse().getHeaders();
        headers.set(H_X_CONTENT_TYPE_OPTIONS, "nosniff");
        headers.set(H_X_FRAME_OPTIONS, "DENY");
        headers.set(H_REFERRER_POLICY, "no-referrer");
        headers.set("Permissions-Policy", PERMISSIONS_POLICY);
        headers.set(H_CSP, CSP);
        // 业务响应可能带 token / 手机号，禁止任何中间层与浏览器磁盘缓存
        headers.set(H_CACHE_CONTROL, "no-store");
        // Reactor Netty 默认会带 Server 头，暴露容器类型没有收益
        headers.remove(H_SERVER);

        if (hstsEnabled && isHttps(exchange)) {
            headers.set(H_HSTS, HSTS);
        }

        // 下游两个 Servlet 服务自带 Spring Security 安全头，Gateway 转发响应时是**追加**不是覆盖，
        // 会出现 X-Content-Type-Options / X-Frame-Options / Cache-Control 各两遍。
        // 提交前把重复值收敛成首个（网关设定值），避免对外响应头重复。
        exchange.getResponse().beforeCommit(() -> {
            dedup(headers, H_X_CONTENT_TYPE_OPTIONS);
            dedup(headers, H_X_FRAME_OPTIONS);
            dedup(headers, H_CACHE_CONTROL);
            return Mono.empty();
        });
        return chain.filter(exchange);
    }

    private static void dedup(HttpHeaders headers, String name) {
        java.util.List<String> values = headers.get(name);
        if (values != null && values.size() > 1) {
            headers.set(name, values.get(0));
        }
    }

    private static boolean isHttps(ServerWebExchange exchange) {
        String scheme = exchange.getRequest().getURI().getScheme();
        if ("https".equalsIgnoreCase(scheme)) {
            return true;
        }
        // forward-headers-strategy: framework 场景下前置 nginx/SLB 做 TLS 终止，
        // 网关看到的是 http + 可信的 X-Forwarded-Proto。
        String forwarded = exchange.getRequest().getHeaders().getFirst("X-Forwarded-Proto");
        return forwarded != null && forwarded.split(",")[0].trim().equalsIgnoreCase("https");
    }
}
