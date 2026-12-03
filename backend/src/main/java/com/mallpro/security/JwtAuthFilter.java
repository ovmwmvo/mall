package com.mallpro.security;

import com.mallpro.tenant.TenantContext;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;

/**
 * 【第 2 步 · JWT 认证过滤器】
 *
 * 任务：每个请求进来，从 Authorization 头解析 token，把身份塞进两个上下文。
 *
 * 提示：
 *   1. @Slf4j + @Component + extends OncePerRequestFilter（保证每请求只执行一次）。
 *   2. 构造器注入 JwtUtil。
 *   3. 重写 doFilterInternal(request, response, chain)，逻辑：
 *      a) 取 request.getHeader("Authorization")；
 *         若非 null 且以 "Bearer " 开头：
 *           Claims claims = jwtUtil.parse(header.substring(7));  // 7 = "Bearer ".length()
 *           从 claims 取 userId / tenantId（注意是 Number 要 .longValue()），username = claims.getSubject()
 *           造 UsernamePasswordAuthenticationToken(username, null, Collections.emptyList())
 *           塞进 SecurityContextHolder.getContext().setAuthentication(...)
 *           造 LoginUser，set 三个字段，UserContext.set(user)，TenantContext.set(tenantId)
 *           解析异常要 catch 住（log.warn），别让坏 token 炸掉请求
 *      b) try { chain.doFilter(request, response); } finally { UserContext.clear(); TenantContext.clear(); }
 *
 * 最关键的是 finally 里的 clear()：线程池会复用线程，不清上下文，
 * 下一个请求可能读到上一个用户的身份——这是多租户系统的致命 bug。
 *
 * 为什么同时塞两个地方：SecurityContext 给 Spring Security 框架用，
 * UserContext/TenantContext 给业务代码（Cmd/BMO）用。
 */
// TODO: 定义 JwtAuthFilter
@Component
@Slf4j
public class JwtAuthFilter extends OncePerRequestFilter {
    private final JwtUtil jwtUtil;
    public JwtAuthFilter(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            try{
                Claims claims = jwtUtil.parse(header.substring(7));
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
                UserContext.set(user);
                TenantContext.set(tenantId);
            }catch (Exception e){
                log.warn("JWT 解析失败： {}",e.getMessage());
            }
        }
        try{
            chain.doFilter(request, response);
        }finally {UserContext.clear();TenantContext.clear();}
    }
}
