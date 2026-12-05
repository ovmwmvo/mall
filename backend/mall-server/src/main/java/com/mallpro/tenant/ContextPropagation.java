package com.mallpro.tenant;

import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import org.springframework.http.HttpHeaders;

import java.util.ArrayList;
import java.util.List;

/**
 * 【跨进程上下文契约】三架马车第一驾的前置件
 *
 * 对应 yudao 的 TenantRequestInterceptor / TenantSecurityWebFilter：
 * 服务 A 调服务 B 时，ThreadLocal 不会自动跟过去，必须显式塞进请求头，
 * 服务 B 的过滤器再还原成 TenantContext / UserContext。
 *
 * 安全前提：外部请求带 X-Mall-* 头一律拒绝（见 ContextPropagationFilter），
 * 否则任何人带个 X-Mall-Tenant-Id 就能伪装成别的租户。
 */
public final class ContextPropagation {

    public static final String HEADER_INTERNAL_TOKEN = "X-Mall-Internal-Token";
    public static final String HEADER_TENANT_ID = "X-Mall-Tenant-Id";
    public static final String HEADER_USER_ID = "X-Mall-User-Id";
    public static final String HEADER_USERNAME = "X-Mall-Username";
    public static final String HEADER_PERMISSIONS = "X-Mall-Permissions";
    public static final String HEADER_ROLES = "X-Mall-Roles";
    public static final String HEADER_USER_TYPE = "X-Mall-User-Type";

    /** 标记"本次请求是内部调用"，供过滤器跳过 JWT 解析 */
    public static final String ATTR_INTERNAL = "mall.internal.call";

    private ContextPropagation() {
    }

    /**
     * 出站注入：把当前请求的上下文写进 HTTP 头。
     * 真实项目用 Feign RequestInterceptor / RestTemplate 拦截器统一调用它。
     */
    public static void apply(HttpHeaders headers, String internalToken) {
        headers.set(HEADER_INTERNAL_TOKEN, internalToken);
        Long tenantId = TenantContext.get();
        if (tenantId != null) {
            headers.set(HEADER_TENANT_ID, String.valueOf(tenantId));
        }
        LoginUser user = UserContext.get();
        if (user != null) {
            headers.set(HEADER_USER_ID, String.valueOf(user.getUserId()));
            headers.set(HEADER_USERNAME, user.getUsername());
            headers.set(HEADER_PERMISSIONS, String.join(",", nullToEmpty(user.getPermissions())));
            headers.set(HEADER_ROLES, String.join(",", nullToEmpty(user.getRoles())));
            if (user.getUserType() != null) headers.set(HEADER_USER_TYPE, user.getUserType());
        }
    }

    /** 入站解析：逗号分隔的权限串还原成 List */
    public static List<String> split(String value) {
        List<String> result = new ArrayList<>();
        if (value == null || value.isBlank()) {
            return result;
        }
        for (String part : value.split(",")) {
            if (!part.isBlank()) {
                result.add(part.trim());
            }
        }
        return result;
    }

    private static List<String> nullToEmpty(List<String> list) {
        return list == null ? List.of() : list;
    }
}
