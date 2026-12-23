package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.security.DefaultPasswordGuard;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C1 · 重置密码】
 * 提示：
 * 为什么单独做一个命令：编辑用户时我们不改密码（password 为 null 不更新），
 * “重置密码”是独立动作，要走单独的 serviceCode——权限也可以单独控制。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_RESET_PWD,permission = "system:user:list")
public class UserResetPwdCmd extends BaseCmd{
    SysUserMapper userMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final com.mallpro.service.TokenGuardService tokenGuard;
    public UserResetPwdCmd(SysUserMapper userMapper,
                           com.mallpro.service.TokenGuardService tokenGuard) {
        this.userMapper = userMapper;
        this.tokenGuard = tokenGuard;
    }
    @Override
    public void validate(Map<String,String> params){requireLong(params,"id"); require(params,"newPassword");}

    public Object doCmd(Map<String,String> params){
        Long targetId = Long.parseLong(params.get("id"));
        // 【A01 归属覆盖】不能按 id 直接重置别租户用户的密码
        SysUser existing = userMapper.selectById(targetId);
        if (existing == null) throw new BizException(404, "用户不存在");
        requireSameTenant(existing.getTenantId(), "用户不存在");
        SysUser user = new SysUser();
        user.setId(targetId);
        user.setPassword(encoder.encode(params.get("newPassword")));// 重置成默认密码，仍要 BCrypt 加密
        user.setWeakPassword(DefaultPasswordGuard.DEFAULT_PASSWORD.equals(params.get("newPassword")) ? 1 : 0);
        userMapper.updateById(user);
        // 【token 撤销】重置密码后旧 token 作废：拿到旧 token 的人不能继续用，必须用新口令重新登录
        tokenGuard.revokeAll("admin", user.getId());
        return "密码修改成功";
    }
}
