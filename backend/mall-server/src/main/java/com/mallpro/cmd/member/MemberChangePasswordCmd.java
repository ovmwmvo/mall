package com.mallpro.cmd.member;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.MemberUser;
import com.mallpro.mapper.MemberUserMapper;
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
 * 【C 端业主自助改密 · member.changePassword】
 *
 * 与后台 auth.changePassword 同构（那边有详细注释）：
 *   验原密码 → 新密码 6~50 位且不与原密码相同 → BCrypt 重写 → revokeAll 撤销全部会话。
 * 挂在业务进程（member.* 路由到 mall-pro-learn），所以单独一个命令。
 * requireMember()：只接受业主 token，后台 admin token 混进来会 403。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.MEMBER_CHANGE_PASSWORD)
public class MemberChangePasswordCmd extends BaseCmd {

    private static final int MIN_LEN = 6;
    private static final int MAX_LEN = 50;

    private final MemberUserMapper memberUserMapper;
    private final TokenGuardService tokenGuard;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final DefaultPasswordGuard passwordGuard;
    private final ChangePasswordGuardService changeGuard;

    public MemberChangePasswordCmd(MemberUserMapper memberUserMapper, TokenGuardService tokenGuard,
                                   DefaultPasswordGuard passwordGuard,
                                   ChangePasswordGuardService changeGuard) {
        this.memberUserMapper = memberUserMapper;
        this.tokenGuard = tokenGuard;
        this.passwordGuard = passwordGuard;
        this.changeGuard = changeGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireMember();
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
        MemberUser user = memberUserMapper.selectById(current.getUserId());
        if (user == null) {
            throw new BizException(401, "登录已失效，请重新登录");
        }
        long locked = changeGuard.lockedSeconds(MemberLoginCmd.USER_TYPE, current.getUserId());
        if (locked > 0) {
            throw new BizException(429, "旧密码错误次数过多，请 " + (locked + 59) / 60 + " 分钟后再试");
        }
        if (!encoder.matches(params.get("oldPassword"), user.getPassword())) {
            changeGuard.recordFailure(MemberLoginCmd.USER_TYPE, current.getUserId());
            throw new BizException(400, "原密码不正确");
        }

        MemberUser patch = new MemberUser();
        patch.setId(user.getId());
        patch.setPassword(encoder.encode(params.get("newPassword")));
        patch.setWeakPassword(0);   // 改密成功 → 清掉默认口令标记
        memberUserMapper.updateById(patch);

        // 撤销全部会话：当前 access / 其它设备 access / 全部 refresh
        tokenGuard.revokeAll(MemberLoginCmd.USER_TYPE, user.getId());
        changeGuard.clear(MemberLoginCmd.USER_TYPE, user.getId());

        Map<String, Object> result = new HashMap<>();
        result.put("changed", true);
        result.put("message", "密码修改成功，请重新登录");
        return result;
    }
}
