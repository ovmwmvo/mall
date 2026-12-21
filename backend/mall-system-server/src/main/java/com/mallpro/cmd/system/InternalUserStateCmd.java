package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.security.UserContext;
import com.mallpro.service.UserStateGuard;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 【内部调用 · 查询后台用户当前是否可用】
 *
 * 为什么需要它：真分库后 mall-server（业务库账号）读不到 mall_system_learn.sys_user，
 * 但 admin 的 token 会打到 mall-server 的业务命令（goods:list / order:merchantList ...）。
 * 要让「禁用/删除用户后旧 token 立刻失效」在业务域也成立，mall-server 的过滤器通过
 * 内部令牌调用本命令回查状态（带 X-Mall-Internal-Token + 该用户的上下文头）。
 *
 * 安全约束：只允许查「当前上下文里的那个用户」（userId == UserContext.userId），
 * 防止直连 8090 的登录用户拿它枚举别人的启用状态。
 * 注意：经网关访问不到本命令（gateway 的 system 路由是枚举的精确/冒号通配，不含 system.internal.*）。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_INTERNAL_USER_STATE)
public class InternalUserStateCmd extends BaseCmd {

    private final UserStateGuard userStateGuard;

    public InternalUserStateCmd(UserStateGuard userStateGuard) {
        this.userStateGuard = userStateGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLong(params, "userId");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Long userId = Long.parseLong(params.get("userId"));
        Long current = UserContext.getUserId();
        if (current == null || !current.equals(userId)) {
            throw new BizException(403, "仅允许查询当前上下文用户");
        }
        Map<String, Object> result = new HashMap<>();
        result.put("userId", userId);
        result.put("active", userStateGuard.isActive(userId));
        return result;
    }
}
