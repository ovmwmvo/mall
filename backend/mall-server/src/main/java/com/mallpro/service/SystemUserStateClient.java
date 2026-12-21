package com.mallpro.service;

import com.mallpro.tenant.ContextPropagation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * 【业务域校验 admin token 的回源客户端】
 *
 * 为什么需要：真分库后业务进程的 mall_server 账号读不到 mall_system_learn.sys_user
 * （已 REVOKE），但 admin 的 token 会打到业务命令（goods:list / order:merchantList ...）。
 * 要让「禁用/删除用户后旧 token 立刻失效」在业务域也成立，过滤器对 admin token
 * 通过内部令牌调用 system-server 的 system.internal.userState 回查最新状态。
 *
 * 协议：带 X-Mall-Internal-Token（ContextPropagationFilter 只认合法令牌）+ 该用户上下文头，
 * system-server 还原 UserContext 后执行命令（命令限制只能查上下文里的同一个 userId）。
 *
 * 降级策略 fail-open：回源超时 / 网络异常 / 响应格式不对 → 记 warn 并暂按可用放行。
 * 理由：可用性优先，system-server 故障时不该连带让业务域所有管理员操作 401；
 * 此时后台域请求仍会被 system-server 自己的过滤器按库状态拦截。
 */
@Slf4j
@Component
public class SystemUserStateClient {

    private final RestTemplate restTemplate;
    private final String internalToken;
    private final String baseUrl;

    public SystemUserStateClient(@Value("${mall.internal.token:}") String internalToken,
                                 @Value("${mall.system-server.base-url:http://127.0.0.1:8090}") String baseUrl) {
        this.internalToken = internalToken;
        this.baseUrl = baseUrl;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(1000);
        this.restTemplate = new RestTemplate(factory);
    }

    /** @return true=可用（fail-open）；false=system-server 明确回答该用户不可用。 */
    @SuppressWarnings("unchecked")
    public boolean isActive(Long userId, Long tenantId, String username) {
        if (userId == null) return false;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set(ContextPropagation.HEADER_INTERNAL_TOKEN, internalToken);
            headers.set(ContextPropagation.HEADER_USER_ID, String.valueOf(userId));
            if (tenantId != null) {
                headers.set(ContextPropagation.HEADER_TENANT_ID, String.valueOf(tenantId));
            }
            if (username != null) {
                headers.set(ContextPropagation.HEADER_USERNAME, username);
            }
            ResponseEntity<Map> resp = restTemplate.exchange(
                    baseUrl + "/app/system.internal.userState?userId=" + userId,
                    HttpMethod.GET, new HttpEntity<>(headers), Map.class);
            Map<String, Object> body = resp.getBody();
            if (body == null) return true;
            Object code = body.get("code");
            Object data = body.get("data");
            if (code instanceof Number && ((Number) code).intValue() == 200 && data instanceof Map) {
                return Boolean.TRUE.equals(((Map<String, Object>) data).get("active"));
            }
            log.warn("[userState] 回源响应异常 userId={} code={}，暂按可用放行", userId, code);
            return true;
        } catch (Exception e) {
            log.warn("[userState] 回源失败 userId={}，暂按可用放行：{}", userId, e.getMessage());
            return true;
        }
    }
}
