package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysRole;
import com.mallpro.mapper.system.SysRoleMapper;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.service.TokenGuardService;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
/**
 * 【C2 · 角色新增/编辑】
 * 任务：和 UserSaveCmd 一样的套路——id 空=新增，非空=编辑。
 * 编辑时一般不允许改 key——前端表单可以禁用该字段。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_ROLE_SAVE,permission = "system:role:list")
public class RoleSaveCmd extends BaseCmd{
    private SysRoleMapper roleMapper;
    private SysUserMapper userMapper;
    private TokenGuardService tokenGuard;
    public RoleSaveCmd(SysRoleMapper roleMapper, SysUserMapper userMapper,
                       TokenGuardService tokenGuard) {
        this.roleMapper=roleMapper;
        this.userMapper=userMapper;
        this.tokenGuard=tokenGuard;
    }
    @Override
    public void validate(Map<String,String>params){require(params,"roleName");require(params,"roleKey");}
//注意：role_key 是程序的权限标识，改它会影响依赖它的代码（如 super_admin 判断），
    public Object doCmd(Map<String,String>params){
        SysRole role = new SysRole();
        role.setRoleName(params.get("roleName"));
        role.setRoleKey(params.get("roleKey"));
        role.setSort(Integer.valueOf(params.getOrDefault("sort","0")));
        role.setStatus(Integer.valueOf(params.getOrDefault("status","1")));
        role.setRemark(params.get("remark"));
        String id = params.get("id");
        if (id==null || id.isBlank()){
            role.setTenantId(TenantContext.get());
            roleMapper.insert(role);
        }else{
            role.setId(Long.valueOf(id));
            // 【A01 归属覆盖】按 id 查目标并校验租户归属，挡住跨租户改角色/停用角色
            SysRole old = roleMapper.selectById(role.getId());
            if (old == null) throw new com.mallpro.common.BizException(404, "角色不存在");
            requireSameTenant(old.getTenantId(), "角色不存在");
            // 改 roleKey（影响依赖它的代码）或改 status（停用角色）→
            // 该角色下用户的旧 token 里的 roles claim 已过时，立刻撤销让其重新登录
            boolean keyOrStatusChanged = !Objects.equals(old.getRoleKey(), role.getRoleKey())
                    || !Objects.equals(old.getStatus(), role.getStatus());
            roleMapper.updateById(role);
            if (keyOrStatusChanged) {
                for (Long uid : userMapper.queryUserIdsByRole(role.getId())) {
                    tokenGuard.revokeAll("admin", uid);
                }
            }
        }
        return role;
    }
}
