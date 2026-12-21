package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.service.TokenGuardService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 【登出 / 撤销当前 token】
 *
 * 背景：JWT 无状态，前端「退出」过去只是删 localStorage，旧 token 在 24h 内仍可调所有命令。
 * 现在登出把当前 token 的 jti 写进 Redis 黑名单，TTL = token 剩余有效期（到期自动清键），
 * JwtAuthFilter 每请求先查黑名单 → 立刻 401。
 *
 * 只撤销「当前这一张」token；要让某用户全部 token 失效（禁用/删除/重置密码）
 * 走 TokenGuardService.revokeAll（见 UserSaveCmd/UserDeleteCmd/UserResetPwdCmd）。
 *
 * 不需要 permission：任何已登录用户都应能退出自己。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.AUTH_LOGOUT)
public class LogoutCmd extends BaseCmd {

    private final TokenGuardService tokenGuard;

    public LogoutCmd(TokenGuardService tokenGuard) {
        this.tokenGuard = tokenGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLogin();
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        LoginUser user = UserContext.get();
        long now = System.currentTimeMillis() / 1000;
        Long exp = user.getExpiresAt();
        long ttlSeconds = exp == null ? 0 : exp - now;
        tokenGuard.blacklist(user.getJti(), ttlSeconds);

        Map<String, Object> result = new HashMap<>();
        result.put("logout", true);
        return result;
    }
}
