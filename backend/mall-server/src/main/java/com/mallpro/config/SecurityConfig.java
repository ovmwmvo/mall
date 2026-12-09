package com.mallpro.config;

import com.mallpro.security.JwtAuthFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * 【第 2 步 · Spring Security 配置】
 *
 * 任务：让 Security 放行请求到 Controller，把认证交给 JWT 过滤器。
 * 这解释了第 1 步末尾"访问 /app/xxx 返回 401"的现象——默认 Security 全拦截，
 * 这里配好就放行了。
 *
 * 提示：
 *   1. @Configuration + @EnableWebSecurity + 构造器注入 JwtAuthFilter。
 *   2. filterChain(HttpSecurity http) 返回 SecurityFilterChain，链式配置：
 *        .csrf(csrf -> csrf.disable())                                    -- 关闭 CSRF（无状态 API）
 *        .cors(cors -> cors.configurationSource(corsConfigurationSource()))
 *        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS)) -- 不用 session
 *        .authorizeHttpRequests(auth -> auth
 *            .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()      -- 预检请求放行
 *            .requestMatchers("/app/auth.login").permitAll()              -- 登录接口放行
 *            .anyRequest().permitAll())                                   -- 其余也放行，权限在 Cmd 层按注解校验
 *        .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class) -- 把 JWT 过滤器插进去
 *        return http.build();
 *   3. corsConfigurationSource() 返回 CorsConfigurationSource，配 CORS：
 *        allowedOriginPatterns = List.of("*")，allowedMethods = GET/POST/PUT/DELETE/OPTIONS，
 *        allowedHeaders = List.of("*")，setAllowCredentials(true)，
 *        最后 source.registerCorsConfiguration("/**", config) 返回 source。
 *
 * 设计要点："认证交给框架（JWT 过滤器），业务权限交给命令元数据（@MiniCmd.permission）"。
 * 所以这里 anyRequest().permitAll() 不是不要权限，而是把权限判断下放到了 AppController。
 */
// TODO: 定义 SecurityConfig
@Configuration
@EnableWebSecurity
public class SecurityConfig {
    // 【2026-12-09 P1】CORS 白名单走配置注入。域名还没定，默认只放本地 Vite 端口；
    // 上线时通过 MALL_CORS_ORIGINS 覆盖成正式域名（逗号分隔）。
    // 绝不能配 "*"：setAllowCredentials(true) + 通配源 = 任意网站带凭证跨域读数据。
    @Value("${mall.cors.allowed-origins:http://localhost:5173,http://localhost:5174}")
    private String allowedOrigins;

    private final JwtAuthFilter jwtAuthFilter;

    public SecurityConfig(JwtAuthFilter jwtAuthFilter) {
        this.jwtAuthFilter = jwtAuthFilter;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth->auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/app/auth.login").permitAll()
                        .anyRequest().permitAll())
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(Arrays.stream(allowedOrigins.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
