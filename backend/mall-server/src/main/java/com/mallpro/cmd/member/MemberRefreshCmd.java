package com.mallpro.cmd.member;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.MemberUser;
import com.mallpro.mapper.MemberUserMapper;
import com.mallpro.security.JwtUtil;
import com.mallpro.service.MemberStateGuard;
import com.mallpro.service.TenantAccessGuard;
import com.mallpro.service.TokenGuardService;
import io.jsonwebtoken.Claims;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 【C 端业主刷新令牌 · member.refresh】（双 token 轮换）
 *
 * 与后台 auth.refresh 同构，区别在：
 *   - 只接受 userType=member 的 refresh 令牌（后台 refresh 走 /app/auth.refresh → 8090）；
 *   - 账号状态查本地 member_user（MemberStateGuard），
 *   - 新 access 用 jwtUtil.generateMember 签（带 userType=member，C 端白名单才认）。
 * allowAnonymous 的原因同 auth.refresh：access 过期时带不了 Authorization，凭参数 refreshToken 校验。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.MEMBER_REFRESH, allowAnonymous = true)
public class MemberRefreshCmd extends BaseCmd {

    private final JwtUtil jwtUtil;
    private final TokenGuardService tokenGuard;
    private final MemberUserMapper memberUserMapper;
    private final MemberStateGuard memberStateGuard;
    private final TenantAccessGuard tenantGuard;

    public MemberRefreshCmd(JwtUtil jwtUtil, TokenGuardService tokenGuard,
                            MemberUserMapper memberUserMapper, MemberStateGuard memberStateGuard,
                            TenantAccessGuard tenantGuard) {
        this.jwtUtil = jwtUtil;
        this.tokenGuard = tokenGuard;
        this.memberUserMapper = memberUserMapper;
        this.memberStateGuard = memberStateGuard;
        this.tenantGuard = tenantGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        require(params, "refreshToken");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Claims claims;
        try {
            claims = jwtUtil.parse(params.get("refreshToken"));
        } catch (Exception e) {
            throw new BizException(401, "刷新令牌无效或已过期，请重新登录");
        }
        if (!"refresh".equals(claims.get("typ"))
                || !MemberLoginCmd.USER_TYPE.equals(String.valueOf(claims.get("userType")))) {
            throw new BizException(401, "刷新令牌无效，请重新登录");
        }
        Long userId;
        Long tenantId;
        try {
            userId = ((Number) claims.get("userId")).longValue();
            tenantId = ((Number) claims.get("tenantId")).longValue();
        } catch (Exception e) {
            throw new BizException(401, "刷新令牌无效，请重新登录");
        }
        String username = claims.getSubject();
        String jti = claims.getId();

        if (!tokenGuard.isRefreshActive(jti, MemberLoginCmd.USER_TYPE, userId)) {
            throw new BizException(401, "登录已失效，请重新登录");
        }
        if (!memberStateGuard.isActive(userId)) {
            throw new BizException(401, "账号已停用，请联系管理员");
        }
        if (!tenantGuard.isActive(tenantId)) {
            throw new BizException(403, "租户已停用，请联系平台管理员");
        }
        if (!tokenGuard.consumeRefresh(jti, MemberLoginCmd.USER_TYPE, userId)) {
            throw new BizException(401, "登录已失效，请重新登录");
        }

        MemberUser user = memberUserMapper.findByUsername(tenantId, username);
        if (user == null) {
            throw new BizException(401, "登录已失效，请重新登录");
        }

        String token = jwtUtil.generateMember(user.getId(), user.getTenantId(),
                user.getUsername(), MemberLoginCmd.USER_TYPE);
        String refreshToken = jwtUtil.generateRefresh(user.getId(), user.getTenantId(),
                user.getUsername(), MemberLoginCmd.USER_TYPE);
        tokenGuard.storeRefresh(jwtUtil.parse(refreshToken).getId(), MemberLoginCmd.USER_TYPE,
                user.getId(), jwtUtil.getRefreshExpirationMs() / 1000);

        Map<String, Object> result = new HashMap<>();
        result.put("token", token);
        result.put("refreshToken", refreshToken);
        result.put("expiresIn", jwtUtil.getExpirationMs() / 1000);
        result.put("userId", user.getId());
        result.put("tenantId", user.getTenantId());
        result.put("nickname", user.getNickname());
        result.put("userType", MemberLoginCmd.USER_TYPE);
        return result;
    }
}
