package com.mallpro.cmd.member;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.MemberUser;
import com.mallpro.mapper.MemberUserMapper;
import com.mallpro.security.JwtUtil;
import com.mallpro.service.LoginGuardService;
import com.mallpro.service.TenantAccessGuard;
import com.mallpro.service.TokenGuardService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 【C 端 · 业主登录】
 *
 * 与后台 auth.login 完全独立：查 member_user 表、签带 userType=member 的 token。
 * tenant 必须显式传——一个手机号在不同小区可以是不同业主。
 */
@Component
// 业主登录时还没有身份，显式开匿名（2026-12-09 代码审计 P0）
@MiniCmd(serviceCode = ServiceCodes.MEMBER_LOGIN, allowAnonymous = true)
public class MemberLoginCmd extends BaseCmd {

    public static final String USER_TYPE = "member";

    private final MemberUserMapper mapper;
    private final JwtUtil jwtUtil;
    private final TenantAccessGuard tenantGuard;
    private final LoginGuardService loginGuard;
    private final TokenGuardService tokenGuard;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public MemberLoginCmd(MemberUserMapper mapper, JwtUtil jwtUtil, TenantAccessGuard tenantGuard,
                          LoginGuardService loginGuard, TokenGuardService tokenGuard) {
        this.mapper = mapper;
        this.jwtUtil = jwtUtil;
        this.tenantGuard = tenantGuard;
        this.loginGuard = loginGuard;
        this.tokenGuard = tokenGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        require(params, "username");
        require(params, "password");
        requireLong(params, "tenantId");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long tenantId = Long.parseLong(params.get("tenantId"));
        String username = params.get("username");
        String account = tenantId + ":" + username;   // 同一手机号在不同小区是不同业主

        // 【P2-5 防爆破】先查锁：锁定期内直接拒绝，不查库、不比对 BCrypt（省算力 + 防枚举）
        long locked = loginGuard.lockedSeconds("member", account);
        if (locked > 0) {
            throw new BizException(429, "失败次数过多，请 " + Math.max(1, (locked + 59) / 60) + " 分钟后再试");
        }

        MemberUser user = mapper.findByUsername(tenantId, username);
        if (user == null || !encoder.matches(params.get("password"), user.getPassword())) {
            // 失败计数；达到阈值这次给出"已锁定"提示（其余仍统一文案防枚举）
            boolean nowLocked = loginGuard.recordFailure("member", account);
            if (nowLocked) {
                throw new BizException(429, "失败次数过多，账号已临时锁定，请稍后再试");
            }
            throw new BizException("手机号或密码错误");   // 不区分账号错/密码错，防枚举
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw new BizException("账号已停用");
        }
        // 账号没问题，还要看整个租户有没有被平台停用（账号密码都对了才走到这，
        // 不会让陌生人靠报错枚举租户状态）
        tenantGuard.assertLoginAllowed(tenantId);

        // 密码验证通过 → 清零失败计数（避免"成功一次后攒着旧账"）
        loginGuard.clear("member", account);

        String token = jwtUtil.generateMember(user.getId(), user.getTenantId(),
                user.getUsername(), USER_TYPE);
        // 【双 token】access 短效 + refresh 长效（Redis 登记、一次性轮换）
        String refreshToken = jwtUtil.generateRefresh(user.getId(), user.getTenantId(),
                user.getUsername(), USER_TYPE);
        tokenGuard.storeRefresh(jwtUtil.parse(refreshToken).getId(), USER_TYPE,
                user.getId(), jwtUtil.getRefreshExpirationMs() / 1000);
        Map<String, Object> result = new HashMap<>();
        result.put("token", token);
        result.put("refreshToken", refreshToken);
        result.put("expiresIn", jwtUtil.getExpirationMs() / 1000);
        result.put("userId", user.getId());
        result.put("tenantId", user.getTenantId());
        result.put("nickname", user.getNickname());
        result.put("userType", USER_TYPE);
        return result;
    }
}
