package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.security.DefaultPasswordGuard;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.service.ChangePasswordGuardService;
import com.mallpro.service.TokenGuardService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 【后台自助改密 · auth.changePassword】
 *
 * 和 system:user:resetPwd（管理员重置别人密码）不同：这是已登录用户改「自己的」密码，
 * 不需要任何 permission（任何登录用户都该能改自己的密码），但必须验原密码。
 *
 * 流程：
 *   1) 校验身份：必须已登录，且不是 C 端业主（member token 走 member.changePassword）
 *   2) 参数校验：原密码/新密码必填；新密码长度 6~50；新密码不得与原密码相同
 *   3) 按 userId 查 sys_user，比对原密码 BCrypt（encoder.matches）
 *   4) 写新 BCrypt 密文（只更新 password 这一列）
 *   5) tokenGuard.revokeAll("admin", userId)：
 *      - jwt:revokeBefore → 该用户所有 access 立刻失效（包括当前这张）
 *      - revokeAllRefresh  → 该用户所有 refresh 作废（改密后旧设备不能续期）
 *   6) 前端拿到成功响应后清本地登录态并跳登录页，用新密码重新登录。
 *
 * 为什么改密要撤销全部会话：密码可能正是因为怀疑泄露才改的；
 * 如果旧 token / 旧 refresh 还能用，改密就形同虚设。这是与重置密码（UserResetPwdCmd）一致的口径。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.AUTH_CHANGE_PASSWORD)
public class AuthChangePasswordCmd extends BaseCmd {

    private static final int MIN_LEN = 6;
    private static final int MAX_LEN = 50;

    private final SysUserMapper userMapper;
    private final TokenGuardService tokenGuard;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final DefaultPasswordGuard passwordGuard;
    private final ChangePasswordGuardService changeGuard;

    public AuthChangePasswordCmd(SysUserMapper userMapper, TokenGuardService tokenGuard,
                                DefaultPasswordGuard passwordGuard,
                                ChangePasswordGuardService changeGuard) {
        this.userMapper = userMapper;
        this.tokenGuard = tokenGuard;
        this.passwordGuard = passwordGuard;
        this.changeGuard = changeGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLogin();
        // 三端隔离：本命令挂在 system 进程（网关只暴露 auth.changePassword），
        // 但同一套 JWT 密钥也能解析 member token → 必须显式拒绝业主身份，
        // 否则会拿 member_user.id 去查 sys_user 改错人。
        if (isMember()) {
            throw new BizException(403, "请使用业主端修改密码");
        }
        require(params, "oldPassword");
        require(params, "newPassword");
        String newPassword = params.get("newPassword");
        if (newPassword.length() < MIN_LEN || newPassword.length() > MAX_LEN) {
            throw new BizException(400, "新密码长度需 " + MIN_LEN + "~" + MAX_LEN);
        }
        if (newPassword.equals(params.get("oldPassword"))) {
            throw new BizException(400, "新密码不能与原密码相同");
        }
        // 开关打开时，新口令不能还是默认口令（否则改了等于没改），长度口径也统一由 guard 管
        passwordGuard.validateNewPassword(newPassword);
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        LoginUser current = UserContext.get();
        SysUser user = userMapper.selectById(current.getUserId());
        if (user == null) {
            throw new BizException(401, "登录已失效，请重新登录");
        }
        // 锁定检查：连续猜错旧密码达阈值后临时锁定，防止拿受限 token 无限爆破
        long locked = changeGuard.lockedSeconds("admin", current.getUserId());
        if (locked > 0) {
            throw new BizException(429, "旧密码错误次数过多，请 " + (locked + 59) / 60 + " 分钟后再试");
        }
        // 原密码错：记入改密专用失败计数（与登录失败计数分开，不影响登录锁定）
        if (!encoder.matches(params.get("oldPassword"), user.getPassword())) {
            changeGuard.recordFailure("admin", current.getUserId());
            throw new BizException(400, "原密码不正确");
        }

        SysUser patch = new SysUser();
        patch.setId(user.getId());
        patch.setPassword(encoder.encode(params.get("newPassword")));
        patch.setWeakPassword(0);   // 改密成功 → 清掉默认口令标记
        userMapper.updateById(patch);

        // 撤销全部会话：当前 access、其它设备 access、全部 refresh 一并失效
        tokenGuard.revokeAll("admin", user.getId());
        changeGuard.clear("admin", user.getId());   // 改密成功清零失败计数与锁定

        Map<String, Object> result = new HashMap<>();
        result.put("changed", true);
        result.put("message", "密码修改成功，请重新登录");
        return result;
    }
}
