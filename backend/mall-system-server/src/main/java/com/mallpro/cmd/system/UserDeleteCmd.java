package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 【C1 · 删除用户】
 * 按 id 删除用户。
 * 关键点：yml 里配了逻辑删除（logic-delete-field: deleted），
 * 所以 deleteById 实际执行的是 UPDATE sys_user SET deleted=1 WHERE id=?，数据还在表里。
 * 这就是为什么删除后列表里看不到了，但数据库里记录没少。
 */

@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_DELETE,permission = "system:user:list")
public class UserDeleteCmd extends BaseCmd {
    private SysUserMapper userMapper;
    private com.mallpro.service.TokenGuardService tokenGuard;
    public UserDeleteCmd(SysUserMapper userMapper,
                         com.mallpro.service.TokenGuardService tokenGuard) {
        this.userMapper = userMapper;
        this.tokenGuard = tokenGuard;
    }
    @Override
    public void validate(Map<String, String> params) {
        requireLong(params,"id");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
       Long id = Long.parseLong(params.get("id"));
       // 【A01 归属覆盖】不能按 id 直接删别租户用户
       SysUser existing = userMapper.selectById(id);
       if (existing == null) throw new BizException(404, "用户不存在");
       requireSameTenant(existing.getTenantId(), "用户不存在");

       if (id.equals(UserContext.getUserId())){
           throw new BizException(403,"不能删除当前用户");
       }

       List<String> roles = userMapper.queryRoles(id);
       if (roles != null && roles.contains("super_admin")){
           throw new BizException(403,"不能删除超级管理员");
       }
       userMapper.deleteById(id);
       // 【token 撤销】删除用户后，他手里还没过期的 token 一并作废
       tokenGuard.revokeAll("admin", id);
       return "删除成功";
    }
}
