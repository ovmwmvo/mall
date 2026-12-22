package com.mallpro.cmd.member;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ClientIpContext;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.MemberUser;
import com.mallpro.mapper.MemberUserMapper;
import com.mallpro.security.DefaultPasswordGuard;
import com.mallpro.security.JwtUtil;
import com.mallpro.service.CaptchaService;
import com.mallpro.service.LoginGuardService;
import com.mallpro.service.TenantAccessGuard;
import com.mallpro.service.TokenGuardService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 【C 端 · 业主登录】
 *
 * 与后台 auth.login 完全独立：查 member_user 表、签带 userType=member 的 token。
 * tenant 必须显式传——一个手机号在不同小区可以是不同业主。
 *
 * 防爆破与后台同构（LoginCmd 有详细注释）：
 *   ① IP 速率：同一 IP 每分钟请求上限（每个登录请求都计）
 *   ② IP 封禁：同一 IP 失败累计超上限 → 封禁（成功不清零）
 *   ③ 账号锁：tenantId:username 维度连续失败 → 锁定
 *   ④ 验证码：账号失败达到阈值后必须带 member.captcha 拿到的 captchaId + captchaCode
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
    private final CaptchaService captchaService;
    private final DefaultPasswordGuard passwordGuard;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    /** 账号失败次数达到该值后，登录必须带图形验证码 */
    @Value("${mall.captcha.required-after-failures:2}")
    private int captchaAfterFailures = 2;

    public MemberLoginCmd(MemberUserMapper mapper, JwtUtil jwtUtil, TenantAccessGuard tenantGuard,
                          LoginGuardService loginGuard, TokenGuardService tokenGuard,
                          CaptchaService captchaService, DefaultPasswordGuard passwordGuard) {
        this.mapper = mapper;
        this.jwtUtil = jwtUtil;
        this.tenantGuard = tenantGuard;
        this.loginGuard = loginGuard;
        this.tokenGuard = tokenGuard;
        this.captchaService = captchaService;
        this.passwordGuard = passwordGuard;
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
        String ip = ClientIpContext.get();

        // 【IP 维度 ① 速率】每个登录请求都计数（挡高频撞库 / BCrypt 算力打满）
        if (!loginGuard.tryAcquireIp(ip)) {
            throw new BizException(429, "操作过于频繁，请 1 分钟后再试");
        }
        // 【IP 维度 ② 封禁】同一 IP 累计失败过多（换着手机号猜也会被挡）
        long ipLocked = loginGuard.lockedSeconds("ip", ip);
        if (ipLocked > 0) {
            throw new BizException(429, "当前网络登录失败次数过多，请 "
                    + Math.max(1, (ipLocked + 59) / 60) + " 分钟后再试");
        }

        // 【P2-5 防爆破】先查账号锁：锁定期内直接拒绝，不查库、不比对 BCrypt（省算力 + 防枚举）
        long locked = loginGuard.lockedSeconds("member", account);
        if (locked > 0) {
            throw new BizException(429, "失败次数过多，请 " + Math.max(1, (locked + 59) / 60) + " 分钟后再试");
        }

        // 【图形验证码】自适应：账号失败达到阈值必须带；前端每次都带（captchaId 存在就校验）
        boolean captchaRequired = loginGuard.failureCount("member", account) >= captchaAfterFailures;
        String captchaId = params.get("captchaId");
        String captchaCode = params.get("captchaCode");
        if (captchaRequired || (captchaId != null && !captchaId.isBlank())) {
            if (captchaId == null || captchaId.isBlank()
                    || captchaCode == null || captchaCode.isBlank()) {
                throw new BizException(400, "请输入验证码");
            }
            if (!captchaService.verify(captchaId, captchaCode)) {
                throw recordFail(account, ip, 400, "验证码错误或已过期，请刷新后重试");
            }
        }

        MemberUser user = mapper.findByUsername(tenantId, username);
        if (user == null || !encoder.matches(params.get("password"), user.getPassword())) {
            throw recordFail(account, ip);
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            throw new BizException("账号已停用");
        }
        // 账号没问题，还要看整个租户有没有被平台停用（账号密码都对了才走到这，
        // 不会让陌生人靠报错枚举租户状态）
        tenantGuard.assertLoginAllowed(tenantId);

        // 密码验证通过 → 只清账号维度失败计数（IP 维度不清：防止用正常账号洗白 IP 失败账）
        loginGuard.clear("member", account);

        // 【默认口令强制修改】同后台：明文命中默认口令则签受限 access（开关默认关）
        boolean mustChange = passwordGuard.isDefaultPassword(params.get("password"));
        // 【启动自检优化】维护 weak_password 标记（独立于 guard 开关，直接判明文）
        String rawPwd = params.get("password");
        int weakFlag = DefaultPasswordGuard.DEFAULT_PASSWORD.equals(rawPwd) ? 1 : 0;
        if (!Integer.valueOf(weakFlag).equals(user.getWeakPassword())) {
            MemberUser flagPatch = new MemberUser();
            flagPatch.setId(user.getId());
            flagPatch.setWeakPassword(weakFlag);
            mapper.updateById(flagPatch);
        }
        String token = jwtUtil.generateMember(user.getId(), user.getTenantId(),
                user.getUsername(), USER_TYPE, mustChange);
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
        result.put("mustChangePassword", mustChange);   // 前端据此弹出不可关闭的改密对话框
        return result;
    }

    private BizException recordFail(String account, String ip) {
        return recordFail(account, ip, 500, "手机号或密码错误");
    }

    /**
     * 记一次失败（账号维度 + IP 维度）并返回要抛的异常。
     * 达到阈值那一次给出"已锁定/已封禁"提示，其余保持调用方给的文案 + 错误码防枚举。
     * 优先级：IP 封禁 > 账号锁定 > 普通失败文案。
     */
    private BizException recordFail(String account, String ip, int failCode, String failMsg) {
        boolean nowLocked = loginGuard.recordFailure(USER_TYPE, account);
        boolean ipNowLocked = ip != null && !ip.isBlank() && loginGuard.recordFailure("ip", ip);
        if (ipNowLocked) {
            return new BizException(429, "当前网络登录失败次数过多，请稍后再试");
        }
        if (nowLocked) {
            return new BizException(429, "失败次数过多，账号已临时锁定，请稍后再试");
        }
        return new BizException(failCode, failMsg);
    }
}
