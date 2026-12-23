package com.mallpro.tenant;

import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 【入站上下文过滤器】三架马车第一驾前置件（从本体移植，适配 learn）
 *
 * 三种请求：
 *   1. 带合法内部令牌 → 从头还原 tenantId / userId / 权限，供下游服务使用
 *   2. 带 X-Mall-* 头但令牌不对（外部伪造）→ 403，防止伪装成别的租户
 *   3. 没带这些头 → 原样放行，交给 JwtAuthFilter 正常解析
 *
 * 与本体版的差异：本体用 SecurityEventService 写安全事件告警（M2 安全链），
 * learn 没有那条链，这里用 Slf4j.warn 记录伪造告警——防伪造行为一致，
 * 只是告警落点从"安全事件表"降为"日志"。真拆进程前若引入 M2，把这一行换回去即可。
 *
 * @Order 必须早于 JwtAuthFilter，否则内部调用会被当成未登录。
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@Component
public class ContextPropagationFilter extends OncePerRequestFilter {

    /** 支持多个合法令牌（逗号分隔），用于新旧令牌平滑轮换 */
    private final Set<String> internalTokens;

    public ContextPropagationFilter(@Value("${mall.internal.token:}") String token,
                                    @Value("${mall.internal.tokens:}") String tokens) {
        Set<String> set = new HashSet<>();
        if (token != null && !token.isBlank()) set.add(token.trim());
        if (tokens != null) {
            Arrays.stream(tokens.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .forEach(set::add);
        }
        this.internalTokens = set;
    }

    private boolean validToken(String token) {
        return token != null && internalTokens.contains(token);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String token = request.getHeader(ContextPropagation.HEADER_INTERNAL_TOKEN);
        boolean hasInternalHeaders = hasAnyInternalHeader(request);

        // 情况 2：外部伪造内部头 —— 比"没有多租户"更危险，直接拒
        if (hasInternalHeaders && !validToken(token)) {
            log.warn("[SECURITY][SECURITY_EVENT:INTERNAL_FORGED] 伪造内部上下文头: uri={} remote={} headers={}",
                    request.getRequestURI(), request.getRemoteAddr(), internalHeaderNames(request));
            response.setStatus(403);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":403,\"msg\":\"禁止伪造内部上下文头\",\"data\":null}");
            return;
        }

        boolean internal = hasInternalHeaders && validToken(token);

        if (!internal) {
            // 情况 3：普通外部请求，JWT 过滤器负责设置上下文
            chain.doFilter(request, response);
            return;
        }

        // 情况 1：内部调用，还原跨进程传来的上下文
        try {
            String tenantRaw = request.getHeader(ContextPropagation.HEADER_TENANT_ID);
            Long tenantId = tenantRaw == null ? null : Long.valueOf(tenantRaw);
            TenantContext.set(tenantId);

            LoginUser user = new LoginUser();
            String userRaw = request.getHeader(ContextPropagation.HEADER_USER_ID);
            user.setUserId(userRaw == null ? null : Long.valueOf(userRaw));
            user.setTenantId(tenantId);
            user.setUsername(request.getHeader(ContextPropagation.HEADER_USERNAME));
            user.setPermissions(ContextPropagation.split(
                    request.getHeader(ContextPropagation.HEADER_PERMISSIONS)));
            user.setUserType(request.getHeader(ContextPropagation.HEADER_USER_TYPE));
            user.setRoles(ContextPropagation.split(
                    request.getHeader(ContextPropagation.HEADER_ROLES)));
            UserContext.set(user);

            request.setAttribute(ContextPropagation.ATTR_INTERNAL, Boolean.TRUE);
            chain.doFilter(request, response);
        } finally {
            // 内部调用的上下文由本过滤器清理（JwtAuthFilter 会跳过）
            UserContext.clear();
            TenantContext.clear();
        }
    }

    private boolean hasAnyInternalHeader(HttpServletRequest request) {
        return request.getHeader(ContextPropagation.HEADER_INTERNAL_TOKEN) != null
                || request.getHeader(ContextPropagation.HEADER_TENANT_ID) != null
                || request.getHeader(ContextPropagation.HEADER_USER_ID) != null
                || request.getHeader(ContextPropagation.HEADER_USERNAME) != null
                || request.getHeader(ContextPropagation.HEADER_PERMISSIONS) != null
                || request.getHeader(ContextPropagation.HEADER_ROLES) != null
                || request.getHeader(ContextPropagation.HEADER_USER_TYPE) != null;
    }

    /** 只列头名不列值，避免把内部令牌写进日志 */
    private String internalHeaderNames(HttpServletRequest request) {
        StringBuilder sb = new StringBuilder();
        java.util.Enumeration<String> names = request.getHeaderNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (name.startsWith("X-Mall-")) {
                if (sb.length() > 0) sb.append(',');
                sb.append(name);
            }
        }
        return sb.toString();
    }
}
