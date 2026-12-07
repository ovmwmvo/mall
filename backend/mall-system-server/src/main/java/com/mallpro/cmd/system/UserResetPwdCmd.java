package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Map;



/**
 * 【C1 · 重置密码】
 *
 * 任务：把指定用户的密码重置成固定值（123456）。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_RESET_PWD, permission = "system:user:list")
 *      extends BaseCmd。构造器注入 SysUserMapper；BCryptPasswordEncoder new 一个字段。
 *   2. validate：requireLong(params, "id")。
 *   3. doCmd：
 *        SysUser user = new SysUser();
 *        user.setId(Long.valueOf(params.get("id")));
 *        user.setPassword(encoder.encode("123456"));   // 重置成默认密码，仍要 BCrypt 加密
 *        userMapper.updateById(user);
 *        return "密码已重置为 123456";
 *
 * 为什么单独做一个命令：编辑用户时我们不改密码（password 为 null 不更新），
 * “重置密码”是独立动作，要走单独的 serviceCode——权限也可以单独控制。
 */
// TODO: 定义 UserResetPwdCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_RESET_PWD,permission = "system:user:list")
public class UserResetPwdCmd extends BaseCmd{
    SysUserMapper userMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    public UserResetPwdCmd(SysUserMapper userMapper) {this.userMapper = userMapper;}
    @Override
    public void validate(Map<String,String> params){requireLong(params,"id"); require(params,"newPassword");}

    public Object doCmd(Map<String,String> params){
        SysUser user = new SysUser();
        user.setId(Long.parseLong(params.get("id")));
        user.setPassword(encoder.encode(params.get("newPassword")));
        userMapper.updateById(user);
        return "密码修改成功";
    }
}
