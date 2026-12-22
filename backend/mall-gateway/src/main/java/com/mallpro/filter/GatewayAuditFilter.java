package com.mallpro.filter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * 【第 11 期 · 网关侧审计】source=proxy 的落点
 *
 * 第 10 期双写审计分两段：
 *   主服务转发前记一条 source=proxy → system-server 执行时记一条 source=local（落 sys_audit_log）
 * 第 11 期 SystemGateway 下线，Gateway 直连 system-server：
 *   proxy 这段如果还硬写库，Gateway 就得引 JDBC + sys_* Mapper——WebFlux 网关不该碰业务库。
 * 所以 proxy 这半边降级为**结构化访问日志**（可接入 ELK / Loki 做链路串联），
 * local 那半边仍在 system-server 落库，双写语义保留、职责更干净。
 *
 * 日志格式（grep "GATEWAY_AUDIT" 即可链路追踪）：
 *   GATEWAY_AUDIT source=proxy serviceCode=... method=... status=... costMs=... uri=...
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GatewayAuditFilter implements WebFilter {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        long start = System.currentTimeMillis();
        String uri = exchange.getRequest().getURI().getPath();
        String method = exchange.getRequest().getMethod().name();
        // serviceCode 是 /app/{serviceCode} 的最后一段；非 /app/ 路径记 "-"
        String serviceCode = uri.startsWith("/app/") ? uri.substring("/app/".length()) : "-";

        return chain.filter(exchange).doFinally(signal -> {
            // Spring Framework 7 移除了 getRawStatusCode()，改用 getStatusCode().value()
            Integer status = exchange.getResponse().getStatusCode() == null
                    ? null : exchange.getResponse().getStatusCode().value();
            log.info("GATEWAY_AUDIT source=proxy serviceCode={} method={} status={} costMs={} uri={}",
                    serviceCode, method, status, System.currentTimeMillis() - start, uri);
        });
    }
}
