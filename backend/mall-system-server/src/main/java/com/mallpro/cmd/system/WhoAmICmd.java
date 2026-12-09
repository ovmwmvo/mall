package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 【第 2 步 · 查看当前登录态】
 * 任务：验证 JWT 过滤器是否正确把身份注入了 UserContext。
 * 这个命令是测试 JWT 链路的探针：
 *   不带 token 调 → validate 里 requireLogin 抛 401
 *   带 token 调    → 过滤器注入上下文 → 这里能读到用户信息
 * 前端 store/user.js 的 restore() 刷页面时调的就是它。
 */

@Component
@MiniCmd(serviceCode = ServiceCodes.AUTH_WHOAMI)
public class WhoAmICmd extends BaseCmd{
    @Override
    public void validate(Map<String,String>params){
        requireLogin();
    }

    @Override
    public Object doCmd(Map<String,String>params){
        LoginUser user = UserContext.get();
        //造 Map 返回 userId / tenantId / username / authenticated(true)
        Map<String,Object> result = new HashMap<>();
        result.put("userId",user.getUserId());
        result.put("tenantId",user.getTenantId());
        result.put("username",user.getUsername());
        result.put("authenticated",true);
        return result;
    }
}
