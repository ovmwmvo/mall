package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.security.JwtUtil;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.service.TokenGuardService;
import io.jsonwebtoken.Claims;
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
    private final JwtUtil jwtUtil;

    public LogoutCmd(TokenGuardService tokenGuard, JwtUtil jwtUtil) {
        this.tokenGuard = tokenGuard;
        this.jwtUtil = jwtUtil;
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

        // 【双 token】登出必须连 refresh 一起断掉，否则 access 过期后还能续出新 access。
        // 前端会带 refreshToken 参数 → 精确撤销这一张；老客户端没带 → 兜底撤销该用户全部 refresh。
        boolean refreshRevoked = false;
        String rt = params == null ? null : params.get("refreshToken");
        if (rt != null && !rt.isBlank()) {
            try {
                Claims c = jwtUtil.parse(rt);
                if ("refresh".equals(c.get("typ")) && c.get("userId") instanceof Number
                        && user.getUserId().equals(((Number) c.get("userId")).longValue())) {
                    tokenGuard.revokeRefresh(c.getId(), "admin", user.getUserId());
                    refreshRevoked = true;
                }
            } catch (Exception ignore) {
                // 过期/伪造的 refresh 无需处理：access 黑名单照旧生效
            }
        }
        if (!refreshRevoked) {
            tokenGuard.revokeAllRefresh("admin", user.getUserId());
        }

        Map<String, Object> result = new HashMap<>();
        result.put("logout", true);
        return result;
    }
}
