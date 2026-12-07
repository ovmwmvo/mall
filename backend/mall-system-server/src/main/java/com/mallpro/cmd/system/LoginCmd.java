package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.security.JwtUtil;
import com.mallpro.service.TenantAccessGuard;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 【第 2 步 · 登录命令】★ 核心
 *
 * 任务：验证密码 → 查权限角色 → 签发 JWT → 返回结果。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.AUTH_LOGIN)，extends BaseCmd。
 *   2. 构造器注入 SysUserMapper 和 JwtUtil；BCryptPasswordEncoder 直接 new 一个字段。
 *   3. validate(params)：require(params, "username"); require(params, "password");
 *   4. doCmd(params) 步骤：
 *        a) 取用户名密码，userMapper.findByUsername(username)
 *        b) 空 → throw new BizException("用户名或密码错误")
 *        c) !encoder.matches(password, user.getPassword()) → 同样抛错（BCrypt 不可逆，只能 matches 比对）
 *        d) status 不为 1 → throw new BizException("账号已停用")
 *        e) userMapper.queryPermissions(user.getId()) / queryRoles(user.getId()) 查 RBAC
 *        f) jwtUtil.generate(user.getId(), user.getTenantId(), username) 签 token
 *        g) 造 Map 返回：token / userId / tenantId / nickname / permissions / roles
 *
 * 安全要点：密码绝不能明文存库（schema.sql 里是 BCrypt 哈希），
 * 比对必须用 encoder.matches(明文, 密文)，不能用 equals。
 * 用户名错和密码错都返回同一个提示——防止暴力破解时枚举用户名。
 */
// TODO: 定义 LoginCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.AUTH_LOGIN)
public class LoginCmd extends BaseCmd {
    private final SysUserMapper userMapper;
    private final JwtUtil jwtUtil;
    private final TenantAccessGuard tenantGuard;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public LoginCmd(SysUserMapper userMapper, JwtUtil jwtUtil, TenantAccessGuard tenantGuard){
        this.userMapper = userMapper;
        this.jwtUtil = jwtUtil;
        this.tenantGuard = tenantGuard;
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

        List<SysUser>users = userMapper.findByUsername(username);
        if(users.isEmpty()){
            throw new BizException("用户名或密码错误");
        }
        SysUser user = users.get(0);

        if(!encoder.matches(password,user.getPassword())){
            throw new BizException("用户名或密码错误");
        }

        if (user.getStatus() == null || user.getStatus() != 1){
            throw new BizException("账号已停用");
        }
        // 平台超管 tenant_id=0 由 TenantAccessGuard 豁免；商户管理员随租户启停
        tenantGuard.assertLoginAllowed(user.getTenantId());

        List<String> permissions = userMapper.queryPermissions(user.getId());
        List<String> roles = userMapper.queryRoles(user.getId());

        String token = jwtUtil.generate(user.getId(), user.getTenantId(), username, permissions, roles);

        Map<String,Object> result = new HashMap<>();
        result.put("token",token);
        result.put("userId",user.getId());
        result.put("tenantId",user.getTenantId());
        result.put("nickname",user.getNickname());
        result.put("permissions",permissions);
        result.put("roles",roles);
        return result;
    }


}
