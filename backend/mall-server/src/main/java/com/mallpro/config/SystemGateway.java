package com.mallpro.config;

import com.mallpro.common.BizException;
import com.mallpro.common.R;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.ContextPropagation;
import com.mallpro.tenant.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.Set;

/**
 * 【第 10 期 · 网关转发器】
 *
 * 主服务收到 system:/tenant:/audit: 前缀的命令时，不本地执行，
 * 而是用 HTTP 转发到 system-server（8090），并透传上下文：
 *
 *   主服务 JwtAuthFilter 解析 JWT → UserContext/TenantContext（ThreadLocal）
 *        ↓ ContextPropagation.apply() 写进 X-Mall-* 内部头
 *   system-server 的 ContextPropagationFilter 校验令牌 + 还原上下文
 *        ↓ TenantLineInnerInterceptor 按还原的 tenant_id 拼 SQL
 *   system-server 的 AppController 执行本地命令
 *
 * 这正是第 8 期前置件的用途——ThreadLocal 不会跨 JVM，必须显式传。
 */
@Component
@Slf4j
public class SystemGateway {

    /** 需要转发到 system-server 的命令前缀 */
    private static final Set<String> FORWARD_PREFIXES = Set.of("system:", "tenant:", "audit:");

    /**
     * auth.login / auth.whoami 也归 system-server（查 sys_user）。
     * 注意：auth.login 是未登录请求，UserContext 为空，转发时只带内部令牌不带身份头。
     */
    private static final Set<String> FORWARD_EXACT = Set.of(
            "auth.login", "auth.whoami", "system.context.echo");

    private final RestTemplate restTemplate;
    private final String systemServerUrl;
    private final String internalToken;

    public SystemGateway(RestTemplateBuilder restTemplateBuilder,
                         @Value("${mall.system-server.url:http://localhost:8090}") String systemServerUrl,
                         @Value("${mall.internal.token:}") String internalToken) {
        this.restTemplate = restTemplateBuilder.build();
        this.systemServerUrl = systemServerUrl;
        this.internalToken = internalToken;
    }

    public static boolean shouldForward(String serviceCode) {
        if (serviceCode == null) return false;
        if (FORWARD_EXACT.contains(serviceCode)) return true;
        for (String p : FORWARD_PREFIXES) {
            if (serviceCode.startsWith(p)) return true;
        }
        return false;
    }

    /**
     * 转发请求。返回 system-server 的 R 信封，主服务原样透传给前端。
     * 失败时返回 R.fail(502,...)——网关错误要与业务错误区分。
     */
    @SuppressWarnings("unchecked")
    public R<?> forward(String serviceCode, Map<String, String> params) {
        HttpHeaders headers = new HttpHeaders();
        // 内部令牌：system-server 的 ContextPropagationFilter 校验它
        headers.set(ContextPropagation.HEADER_INTERNAL_TOKEN, internalToken);

        // 上下文透传：把当前线程的 TenantContext/UserContext 写进内部头。
        // 未登录请求（auth.login）两者为空，apply() 会跳过身份头——system-server
        // 的过滤器仍能识别为内部调用（有合法令牌），只是上下文为空，符合登录场景。
        ContextPropagation.apply(headers, internalToken);

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        if (params != null) params.forEach(form::add);

        String url = systemServerUrl + "/app/" + serviceCode;
        try {
            ResponseEntity<R> resp = restTemplate.exchange(
                    url, HttpMethod.POST, new HttpEntity<>(form, headers), R.class);
            if (resp.getBody() == null) {
                return R.fail(502, "system-server 返回空响应");
            }
            return resp.getBody();
        } catch (RestClientException e) {
            log.warn("转发到 system-server 失败：{} → {}：{}", serviceCode, url, e.getMessage());
            return R.fail(502, "system-server 不可用：" + e.getMessage());
        }
    }
}
