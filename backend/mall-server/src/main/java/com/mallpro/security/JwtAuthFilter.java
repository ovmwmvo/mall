package com.mallpro.security;

import com.mallpro.service.MemberStateGuard;
import com.mallpro.service.SystemUserStateClient;
import com.mallpro.service.TenantAccessGuard;
import com.mallpro.service.TokenGuardService;
import com.mallpro.tenant.TenantContext;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;

/**
 * 【第 2 步 · JWT 认证过滤器】
 * 任务：每个请求进来，从 Authorization 头解析 token，把身份塞进两个上下文。
 * 最关键的是 finally 里的 clear()：线程池会复用线程，不清上下文，
 * 下一个请求可能读到上一个用户的身份——这是多租户系统的致命 bug。
 * 为什么同时塞两个地方：SecurityContext 给 Spring Security 框架用，
 * UserContext/TenantContext 给业务代码（Cmd/BMO）用。
 *
 * 【token 撤销 · 2026-12-21】解析完 claims 后、放行之前做三道复核：
 *   1) 单 token 黑名单（登出写入）           → 401 登录已失效
 *   2) 用户级撤销时间点（禁用/删除/重置密码） → 401 登录已失效
 *   3) 用户当前状态：member token 查本地 member_user；admin token 真分库查不到
 *      sys_user，走 SystemUserStateClient 内部回源 system-server → 401 账号已停用
 * 租户停用仍是独立一道（403），保留在原位置。
 */
@Component
@Slf4j
public class JwtAuthFilter extends OncePerRequestFilter {//OncePerRequestFilter（保证每请求只执行一次）。
    private final JwtUtil jwtUtil;
    private final TenantAccessGuard tenantGuard;
    private final TokenGuardService tokenGuard;
    private final MemberStateGuard memberStateGuard;
    private final SystemUserStateClient systemUserStateClient;

    public JwtAuthFilter(JwtUtil jwtUtil, TenantAccessGuard tenantGuard,
                         TokenGuardService tokenGuard, MemberStateGuard memberStateGuard,
                         SystemUserStateClient systemUserStateClient) {
        this.jwtUtil = jwtUtil;
        this.tenantGuard = tenantGuard;
        this.tokenGuard = tokenGuard;
        this.memberStateGuard = memberStateGuard;
        this.systemUserStateClient = systemUserStateClient;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // 内部服务调用：ContextPropagationFilter 已用合法令牌从头还原好上下文，
        // 这里必须跳过 JWT 解析（内部调用没有也不该带用户 JWT）。
        // 不做这个判断，拆进程后下游服务会把内部调用当未登录。
        boolean internalCall = Boolean.TRUE.equals(
                request.getAttribute(com.mallpro.tenant.ContextPropagation.ATTR_INTERNAL));

        String header = request.getHeader("Authorization");
        boolean tenantBlocked = false;
        boolean tokenRejected = false;
        boolean userDisabled = false;
        if (!internalCall && header != null && header.startsWith("Bearer ")) {
            try{
                Claims claims = jwtUtil.parse(header.substring(7));// 7 = "Bearer ".length()
                // 【双 token】refresh 令牌只能放在 auth.refresh / member.refresh 的参数里，
                // 绝不能当 access 用：否则 7 天有效的 refresh 等于把短效 access 直接废掉。
                if ("refresh".equals(claims.get("typ"))) {
                    tokenRejected = true;
                    throw new IllegalStateException("refresh token used as access token");
                }
                Long userId = ((Number)claims.get("userId")).longValue();
                Long tenantId = ((Number)claims.get("tenantId")).longValue();
                String username = claims.getSubject();
                SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(username,null,Collections.emptySet()));
                LoginUser user = new LoginUser();
                user.setUserId(userId);user.setTenantId(tenantId);user.setUsername(username);
                user.setPermissions((java.util.List<String>) claims.get("permissions"));
                user.setRoles((java.util.List<String>) claims.get("roles"));
                Object userType = claims.get("userType");
                user.setUserType(userType == null ? null : userType.toString());
                // 【默认口令强制修改】标记来自 JWT claim，入口闸门据此拦截业务命令
                user.setMustChangePassword(Boolean.TRUE.equals(claims.get(JwtUtil.CLAIM_MUST_CHANGE)));
                // jti / iatMs / exp 供登出与撤销复核使用
                user.setJti(claims.getId());
                user.setExpiresAt(claims.getExpiration() == null ? null : claims.getExpiration().getTime() / 1000);
                Object iatMs = claims.get("iatMs");
                if (iatMs instanceof Number) {
                    user.setIssuedAtMs(((Number) iatMs).longValue());
                } else if (claims.getIssuedAt() != null) {
                    user.setIssuedAtMs(claims.getIssuedAt().getTime());   // 兼容没有 iatMs 的旧 token
                }
                UserContext.set(user);
                TenantContext.set(tenantId);

                // 1) 登出黑名单（按 jti 撤销单张 token）
                // 2) 用户级撤销时间点（禁用/删除/重置密码后，此前的 token 全部失效）
                tokenRejected = tokenGuard.isBlacklisted(user.getJti())
                        || tokenGuard.isRevoked(user.getUserType(), userId, user.getIssuedAtMs());
                // 3) 用户当前状态：业主查本地 member_user；后台用户回源 system-server 查 sys_user
                if (!tokenRejected) {
                    if ("member".equals(user.getUserType())) {
                        userDisabled = !memberStateGuard.isActive(userId);
                    } else {
                        userDisabled = !systemUserStateClient.isActive(userId, tenantId, username);
                    }
                }
                // 停用租户后旧 token 不能继续用：按 tenantId 复核（平台 tenant_id=0 豁免）。
                tenantBlocked = !tenantGuard.isActive(tenantId);
            }catch (Exception e){
                log.warn("[SECURITY_EVENT:JWT_INVALID] JWT 解析失败： {}",e.getMessage());
            }
        }
        try{
            if (tokenRejected) {
                writeJson(response, "{\"code\":401,\"msg\":\"登录已失效，请重新登录\",\"data\":null}");
                return;                       // 不调 chain，但 finally 仍会清上下文
            }
            if (userDisabled) {
                writeJson(response, "{\"code\":401,\"msg\":\"账号已停用，请联系管理员\",\"data\":null}");
                return;
            }
            if (tenantBlocked) {
                writeJson(response, "{\"code\":403,\"msg\":\"租户已停用，请联系平台管理员\",\"data\":null}");
                return;
            }
            chain.doFilter(request, response);
        }finally {UserContext.clear();TenantContext.clear();}
    }

    private void writeJson(HttpServletResponse response, String body) throws IOException {
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(body);
    }
}
