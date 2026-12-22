package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ClientIpContext;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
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
import java.util.List;
import java.util.Map;

/**
 * 【第 2 步 · 登录命令】★ 核心
 * 任务：验证密码 → 查权限角色 → 签发 JWT → 返回结果。
 *   doCmd(params) 步骤：
 *        a) 【IP 限流】同一 IP 每分钟登录请求上限（每请求都计数，超限 429）
 *        b) 【IP 封禁】同一 IP 窗口内失败次数超上限 → 封禁一段时间（成功也不清零）
 *        c) 【账号锁】连续失败达到阈值 → 锁定（锁定期内不查库、不比对 BCrypt）
 *        d) 【验证码】账号失败达到阈值（默认 2 次）必须带验证码；前端每次都带则每次都校验
 *        e) 取用户名密码，userMapper.findByUsername(username)
 *        f) 空 → 记失败；!encoder.matches(password, user.getPassword()) → 记失败（同样文案）
 *        g) status 不为 1 → throw new BizException("账号已停用")
 *        h) queryPermissions / queryRoles 查 RBAC
 *        i) jwtUtil.generate(...) 签 access；jwtUtil.generateRefresh(...) 签 refresh 并登记 Redis
 *        j) 造 Map 返回：token / refreshToken / expiresIn / userId / tenantId / nickname / permissions / roles
 * 安全要点：密码绝不能明文存库（schema.sql 里是 BCrypt 哈希），
 * 比对必须用 encoder.matches(明文, 密文)，不能用 equals。
 * 用户名错和密码错都返回同一个提示——防止暴力破解时枚举用户名。
 */
@Component
// 登录时本来就没有身份，显式开匿名；其余命令一律默认要求登录（2026-12-09 审计订正）
@MiniCmd(serviceCode = ServiceCodes.AUTH_LOGIN, allowAnonymous = true)
public class LoginCmd extends BaseCmd {
    private final SysUserMapper userMapper;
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

    public LoginCmd(SysUserMapper userMapper, JwtUtil jwtUtil, TenantAccessGuard tenantGuard,
                    LoginGuardService loginGuard, TokenGuardService tokenGuard,
                    CaptchaService captchaService, DefaultPasswordGuard passwordGuard) {
        this.userMapper = userMapper;
        this.jwtUtil = jwtUtil;
        this.tenantGuard = tenantGuard;
        this.loginGuard = loginGuard;
        this.tokenGuard = tokenGuard;
        this.captchaService = captchaService;
        this.passwordGuard = passwordGuard;
    }

    @Override
    public void validate(Map<String,String>params){
        require(params,"username");
        require(params,"password");
    }

    @Override
    public Object doCmd(Map<String,String>params){
        String username = params.get("username");
        String password = params.get("password");
        String ip = ClientIpContext.get();

        // 【IP 维度 ① 速率】每个登录请求都计数（成功也计）：挡高频撞库 / 把 BCrypt 打满
        if (!loginGuard.tryAcquireIp(ip)) {
            throw new BizException(429, "操作过于频繁，请 1 分钟后再试");
        }
        // 【IP 维度 ② 封禁】同一 IP 累计失败过多（换着账号猜也会被挡）
        long ipLocked = loginGuard.lockedSeconds("ip", ip);
        if (ipLocked > 0) {
            throw new BizException(429, "当前网络登录失败次数过多，请 "
                    + Math.max(1, (ipLocked + 59) / 60) + " 分钟后再试");
        }

        // 【P2-5 防爆破】先查账号锁：锁定期内直接拒绝，不查库、不比对 BCrypt。
        long locked = loginGuard.lockedSeconds("admin", username);
        if (locked > 0) {
            throw new BizException(429, "失败次数过多，请 " + Math.max(1, (locked + 59) / 60) + " 分钟后再试");
        }

        // 【图形验证码】自适应：账号失败达到阈值必须带；前端每次都带（captchaId 存在就校验）
        boolean captchaRequired = loginGuard.failureCount("admin", username) >= captchaAfterFailures;
        String captchaId = params.get("captchaId");
        String captchaCode = params.get("captchaCode");
        if (captchaRequired || (captchaId != null && !captchaId.isBlank())) {
            if (captchaId == null || captchaId.isBlank()
                    || captchaCode == null || captchaCode.isBlank()) {
                throw new BizException(400, "请输入验证码");
            }
            if (!captchaService.verify(captchaId, captchaCode)) {
                // 验证码错也记一次失败（防拿一张图穷举答案）；但文案明确指出是验证码问题
                throw recordFail(username, ip, 400, "验证码错误或已过期，请刷新后重试");
            }
        }

        List<SysUser>users = userMapper.findByUsername(username);
        if(users.isEmpty()){
            throw recordFail(username, ip);
        }
        SysUser user = users.get(0);

        if(!encoder.matches(password,user.getPassword())){
            throw recordFail(username, ip);
        }

        if (user.getStatus() == null || user.getStatus() != 1){
            throw new BizException("账号已停用");
        }
        // 平台超管 tenant_id=0 由 TenantAccessGuard 豁免；商户管理员随租户启停
        tenantGuard.assertLoginAllowed(user.getTenantId());

        // 密码验证通过 → 只清账号维度失败计数（IP 维度不清：否则一个正常账号就能洗白 IP 的失败账）
        loginGuard.clear("admin", username);

        List<String> permissions = userMapper.queryPermissions(user.getId());
        List<String> roles = userMapper.queryRoles(user.getId());

        // 【默认口令强制修改】登录用的明文就是库里哈希对应的口令，据此签受限 access；
        // 开关关闭时 isDefaultPassword 恒 false，行为与改造前完全一致。
        boolean mustChange = passwordGuard.isDefaultPassword(password);
        // 【启动自检优化】维护 weak_password 标记：独立于 guard 开关，直接判明文。
        // 这样本地开发（开关关）也能标上，启动自检用 count(*) 即可毫秒级判定。
        int weakFlag = DefaultPasswordGuard.DEFAULT_PASSWORD.equals(password) ? 1 : 0;
        if (!Integer.valueOf(weakFlag).equals(user.getWeakPassword())) {
            SysUser flagPatch = new SysUser();
            flagPatch.setId(user.getId());
            flagPatch.setWeakPassword(weakFlag);
            userMapper.updateById(flagPatch);
        }
        String token = jwtUtil.generate(user.getId(), user.getTenantId(), username,
                permissions, roles, mustChange);
        // 【双 token】access 有效期短（默认 30 分钟），另发一张 refresh（默认 7 天）登记在 Redis；
        // 前端 access 过期 401 时用 refresh 换新的一对，用户不用重新输密码。
        String refreshToken = jwtUtil.generateRefresh(user.getId(), user.getTenantId(), username, null);
        tokenGuard.storeRefresh(jwtUtil.parse(refreshToken).getId(), "admin",
                user.getId(), jwtUtil.getRefreshExpirationMs() / 1000);

        Map<String,Object> result = new HashMap<>();
        result.put("token",token);
        result.put("refreshToken", refreshToken);
        result.put("expiresIn", jwtUtil.getExpirationMs() / 1000);   // access 有效秒数，便于前端预判
        result.put("userId",user.getId());
        result.put("tenantId",user.getTenantId());
        result.put("nickname",user.getNickname());
        result.put("permissions",permissions);
        result.put("roles",roles);
        result.put("mustChangePassword", mustChange);   // 前端据此弹出不可关闭的改密对话框
        return result;
    }

    private BizException recordFail(String username, String ip) {
        return recordFail(username, ip, 500, "用户名或密码错误");
    }

    /**
     * 记一次失败（账号维度 + IP 维度）并返回要抛的异常（由调用方 throw，便于编译器识别控制流）。
     * 达到阈值那一次给出"已锁定"提示，其余保持调用方给的文案 + 错误码（防用户名枚举）。
     * 优先级：IP 封禁 > 账号锁定 > 普通失败文案。
     */
    private BizException recordFail(String username, String ip, int failCode, String failMsg) {
        boolean nowLocked = loginGuard.recordFailure("admin", username);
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
