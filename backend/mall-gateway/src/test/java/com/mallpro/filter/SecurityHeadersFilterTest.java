package com.mallpro.filter;

import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 【M2】安全响应头 / HSTS 分支覆盖；不启服务、不连 Nacos。 */
class SecurityHeadersFilterTest {

    private static final WebFilterChain OK = exchange -> Mono.empty();
    private static final String HSTS = "max-age=31536000; includeSubDomains";

    private static MockServerWebExchange exchange(String url, String... headerPairs) {
        MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.get(url);
        for (int i = 0; i + 1 < headerPairs.length; i += 2) {
            builder = builder.header(headerPairs[i], headerPairs[i + 1]);
        }
        return MockServerWebExchange.from(builder.build());
    }

    @Test
    void 明文开发模式发常驻头但不发HSTS() {
        MockServerWebExchange ex = exchange("http://localhost:48080/app/goods:list");
        new SecurityHeadersFilter(false).filter(ex, OK).block();

        var h = ex.getResponse().getHeaders();
        assertEquals("nosniff", h.getFirst("X-Content-Type-Options"));
        assertEquals("DENY", h.getFirst("X-Frame-Options"));
        assertEquals("no-referrer", h.getFirst("Referrer-Policy"));
        assertEquals("no-store", h.getFirst("Cache-Control"));
        assertFalse(h.getFirst("Content-Security-Policy").isBlank());
        assertFalse(h.getFirst("Permissions-Policy").isBlank());
        assertNull(h.getFirst("Strict-Transport-Security"));
    }

    @Test
    void https请求且开关打开时发HSTS() {
        MockServerWebExchange ex = exchange("https://localhost:8443/app/goods:list");
        new SecurityHeadersFilter(true).filter(ex, OK).block();
        assertEquals(HSTS, ex.getResponse().getHeaders().getFirst("Strict-Transport-Security"));
    }

    @Test
    void 开关打开但明文请求不发HSTS() {
        MockServerWebExchange ex = exchange("http://localhost:48080/app/goods:list");
        new SecurityHeadersFilter(true).filter(ex, OK).block();
        assertNull(ex.getResponse().getHeaders().getFirst("Strict-Transport-Security"));
    }

    @Test
    void 前置代理TLS终止按XForwardedProto判定() {
        MockServerWebExchange ex = exchange("http://10.0.0.5:48080/app/goods:list",
                "X-Forwarded-Proto", "https");
        new SecurityHeadersFilter(true).filter(ex, OK).block();
        assertEquals(HSTS, ex.getResponse().getHeaders().getFirst("Strict-Transport-Security"));
    }

    @Test
    void 提交前收敛下游追加的重复头() {
        MockServerWebExchange ex = exchange("http://localhost:48080/app/goods:list");
        new SecurityHeadersFilter(false).filter(ex, OK).block();
        // 模拟 Gateway 转发响应时下游 Spring Security 又追加了同名头
        ex.getResponse().getHeaders().add("X-Content-Type-Options", "nosniff");
        ex.getResponse().getHeaders().add("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate");
        ex.getResponse().setComplete().block();

        assertEquals(1, ex.getResponse().getHeaders().get("X-Content-Type-Options").size());
        assertEquals(1, ex.getResponse().getHeaders().get("Cache-Control").size());
        assertEquals("no-store", ex.getResponse().getHeaders().getFirst("Cache-Control"));
    }

    @Test
    void 移除Server头() {
        MockServerWebExchange ex = exchange("http://localhost:48080/app/goods:list");
        ex.getResponse().getHeaders().set("Server", "reactor-netty/1.2");
        new SecurityHeadersFilter(false).filter(ex, OK).block();
        assertNull(ex.getResponse().getHeaders().getFirst("Server"));
    }
}
