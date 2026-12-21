package com.mallpro.cmd.member;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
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
 * 【C 端业主登出】
 *
 * 与 auth.logout 同一机制：把当前 token 的 jti 写进 Redis 黑名单，TTL=剩余有效期。
 * 命令挂在业务进程（member.* 路由到 mall-pro-learn），所以单独一个命令而不是复用 system 的。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.MEMBER_LOGOUT)
public class MemberLogoutCmd extends BaseCmd {

    private final TokenGuardService tokenGuard;
    private final JwtUtil jwtUtil;

    public MemberLogoutCmd(TokenGuardService tokenGuard, JwtUtil jwtUtil) {
        this.tokenGuard = tokenGuard;
        this.jwtUtil = jwtUtil;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLogin();
        // C 端专属命令：后台 token 不能借它登出（与 member.login 的白名单口径一致）
        LoginUser user = UserContext.get();
        if (user == null || !"member".equals(user.getUserType())) {
            throw new BizException(403, "仅业主端可调用");
        }
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        LoginUser user = UserContext.get();
        long now = System.currentTimeMillis() / 1000;
        Long exp = user.getExpiresAt();
        long ttlSeconds = exp == null ? 0 : exp - now;
        tokenGuard.blacklist(user.getJti(), ttlSeconds);

        // 【双 token】登出连带撤销 refresh：带了 refreshToken 精确撤一张，没带兜底撤该业主全部 refresh
        boolean refreshRevoked = false;
        String rt = params == null ? null : params.get("refreshToken");
        if (rt != null && !rt.isBlank()) {
            try {
                Claims c = jwtUtil.parse(rt);
                if ("refresh".equals(c.get("typ")) && c.get("userId") instanceof Number
                        && user.getUserId().equals(((Number) c.get("userId")).longValue())) {
                    tokenGuard.revokeRefresh(c.getId(), "member", user.getUserId());
                    refreshRevoked = true;
                }
            } catch (Exception ignore) {
                // 过期/伪造的 refresh 忽略
            }
        }
        if (!refreshRevoked) {
            tokenGuard.revokeAllRefresh("member", user.getUserId());
        }

        Map<String, Object> result = new HashMap<>();
        result.put("logout", true);
        return result;
    }
}
