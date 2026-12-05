package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模拟"下游服务"：回显当前进程里还原出来的上下文。
 * 用来验证跨进程透传是否生效——拆微服务后，TenantContext/UserContext
 * 不会自动跟过去，必须靠请求头还原。
 *
 * 不声明 permission：内部调用也要能调，登录态由 requireLogin 保证。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_CONTEXT_ECHO)
public class ContextEchoCmd extends BaseCmd {

    @Override
    public void validate(Map<String, String> params) {
        requireLogin();
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        LoginUser user = UserContext.get();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tenantId", TenantContext.get());
        result.put("userId", user.getUserId());
        result.put("username", user.getUsername());
        result.put("permissions", user.getPermissions());
        result.put("roles", user.getRoles());
        result.put("platform", TenantContext.isPlatform());
        return result;
    }
}
