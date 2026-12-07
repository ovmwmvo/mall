package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysRole;
import com.mallpro.mapper.system.SysRoleMapper;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C2 · 角色新增/编辑】
 *
 * 任务：和 UserSaveCmd 一样的套路——id 空=新增，非空=编辑。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.SYSTEM_ROLE_SAVE, permission = "system:role:list")
 *      extends BaseCmd，构造器注入 SysRoleMapper。
 *   2. validate：require(params, "roleName"); require(params, "roleKey");
 *   3. doCmd：
 *        SysRole role = new SysRole();
 *        role.setRoleName(...); role.setRoleKey(...);
 *        role.setSort(Integer.valueOf(params.getOrDefault("sort","0")));
 *        role.setStatus(Integer.valueOf(params.getOrDefault("status","1")));
 *        role.setRemark(params.get("remark"));
 *        if (id 空) {
 *          role.setTenantId(TenantContext.get());
 *          roleMapper.insert(role);
 *        } else {
 *          role.setId(Long.valueOf(id));
 *          roleMapper.updateById(role);
 *        }
 *        return role;
 *
 * 注意：role_key 是程序的权限标识，改它会影响依赖它的代码（如 super_admin 判断），
 * 编辑时一般不允许改 key——前端表单可以禁用该字段。
 */
// TODO: 定义 RoleSaveCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_ROLE_SAVE,permission = "system:role:list")
public class RoleSaveCmd extends BaseCmd{
    private SysRoleMapper roleMapper;
    public RoleSaveCmd(SysRoleMapper roleMapper) {this.roleMapper=roleMapper;}
    @Override
    public void validate(Map<String,String>params){require(params,"roleName");require(params,"roleKey");}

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
            roleMapper.updateById(role);
        }
        return role;
    }
}
