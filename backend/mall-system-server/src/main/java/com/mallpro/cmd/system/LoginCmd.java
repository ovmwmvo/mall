package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.security.JwtUtil;
import com.mallpro.service.LoginGuardService;
import com.mallpro.service.TenantAccessGuard;
import com.mallpro.service.TokenGuardService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 【第 2 步 · 登录命令】★ 核心
 * 任务：验证密码 → 查权限角色 → 签发 JWT → 返回结果。
 *   doCmd(params) 步骤：
 *        a) 取用户名密码，userMapper.findByUsername(username)
 *        b) 空 → throw new BizException("用户名或密码错误")
 *        c) !encoder.matches(password, user.getPassword()) → 同样抛错（BCrypt 不可逆，只能 matches 比对）
 *        d) status 不为 1 → throw new BizException("账号已停用")
 *        e) userMapper.queryPermissions(user.getId()) / queryRoles(user.getId()) 查 RBAC
 *        f) jwtUtil.generate(user.getId(), user.getTenantId(), username) 签 token
 *        g) 造 Map 返回：token / userId / tenantId / nickname / permissions / roles
 * 安全要点：密码绝不能明文存库（schema.sql 里是 BCrypt 哈希），
 * 比对必须用 encoder.matches(明文, 密文)，不能用 equals。
 * 用户名错和密码错都返回同一个提示——防止暴力破解时枚举用户名。
 */
@Component
// 登录时本来就没有身份，显式开匿名；其余命令一律默认要求登录（2026-12-09 审计订正）
@MiniCmd(serviceCode = ServiceCodes.AUTH_LOGIN, allowAnonymous = true)
public class LoginCmd extends BaseCmd {
    //JwtUtil；BCryptPasswordEncoder 直接 new 一个字段
    private final SysUserMapper userMapper;
    private final JwtUtil jwtUtil;
    private final TenantAccessGuard tenantGuard;
    private final LoginGuardService loginGuard;
    private final TokenGuardService tokenGuard;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
//构造器注入 SysUserMapper
    public LoginCmd(SysUserMapper userMapper, JwtUtil jwtUtil, TenantAccessGuard tenantGuard,
                    LoginGuardService loginGuard, TokenGuardService tokenGuard){
        this.userMapper = userMapper;
        this.jwtUtil = jwtUtil;
        this.tenantGuard = tenantGuard;
        this.loginGuard = loginGuard;
        this.tokenGuard = tokenGuard;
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

        // 【P2-5 防爆破】先查锁：锁定期内直接拒绝，不查库、不比对 BCrypt。
        long locked = loginGuard.lockedSeconds("admin", username);
        if (locked > 0) {
            throw new BizException(429, "失败次数过多，请 " + Math.max(1, (locked + 59) / 60) + " 分钟后再试");
        }

        List<SysUser>users = userMapper.findByUsername(username);
        if(users.isEmpty()){
            throw recordFail(username);
        }
        SysUser user = users.get(0);

        if(!encoder.matches(password,user.getPassword())){
            throw recordFail(username);
        }

        if (user.getStatus() == null || user.getStatus() != 1){
            throw new BizException("账号已停用");
        }
        // 平台超管 tenant_id=0 由 TenantAccessGuard 豁免；商户管理员随租户启停
        tenantGuard.assertLoginAllowed(user.getTenantId());

        // 密码验证通过 → 清零失败计数
        loginGuard.clear("admin", username);

        List<String> permissions = userMapper.queryPermissions(user.getId());
        List<String> roles = userMapper.queryRoles(user.getId());

        String token = jwtUtil.generate(user.getId(), user.getTenantId(), username, permissions, roles);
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
        return result;
    }

    /**
     * 记一次失败并返回要抛的异常（由调用方 throw，便于编译器识别控制流）。
     * 达到阈值那一次给出"已锁定"提示，其余保持统一文案防用户名枚举。
     */
    private BizException recordFail(String username) {
        boolean nowLocked = loginGuard.recordFailure("admin", username);
        if (nowLocked) {
            return new BizException(429, "失败次数过多，账号已临时锁定，请稍后再试");
        }
        return new BizException("用户名或密码错误");
    }

}
