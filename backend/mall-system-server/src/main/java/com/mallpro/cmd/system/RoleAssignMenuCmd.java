package com.mallpro.cmd.system;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.entity.SysRole;
import com.mallpro.entity.SysRoleMenu;
import com.mallpro.mapper.system.SysRoleMapper;
import com.mallpro.mapper.system.SysRoleMenuMapper;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 【C2 · 分配菜单权限】★ 核心
 *
 * 任务：给一个角色重新设置它拥有的菜单——"先删后插"维护 sys_role_menu。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.SYSTEM_ROLE_ASSIGN_MENU, permission = "system:role:list")
 *      extends BaseCmd，构造器注入 SysRoleMapper 和 SysRoleMenuMapper。
 *   2. validate：requireLong(params, "roleId")。
 *      menuIds 允许为空（清空该角色所有菜单），所以不 require。
 *   3. doCmd 加 @Transactional（先删后插必须原子，见下方说明）：
 *        Long roleId = Long.valueOf(params.get("roleId"));
 *        Long tenantId = TenantContext.get();
 *
 *        // 防误操作：超管的菜单不允许改（改了 admin 就废了）
 *        SysRole role = roleMapper.selectById(roleId);
 *        if (role != null && "super_admin".equals(role.getRoleKey()))
 *            throw new BizException(403, "不能修改超级管理员的权限");
 *
 *        // ① 先删旧关联
 *        LambdaQueryWrapper<SysRoleMenu> w = new LambdaQueryWrapper<>();
 *        w.eq(SysRoleMenu::getRoleId, roleId).eq(SysRoleMenu::getTenantId, tenantId);
 *        roleMenuMapper.delete(w);
 *
 *        // ② 再插新关联（menuIds 是逗号分隔的字符串，如 "1,2,11"）
 *        String menuIds = params.get("menuIds");
 *        if (menuIds != null && !menuIds.isBlank()) {
 *            for (String id : menuIds.split(",")) {
 *                SysRoleMenu rm = new SysRoleMenu();
 *                rm.setTenantId(tenantId);
 *                rm.setRoleId(roleId);
 *                rm.setMenuId(Long.valueOf(id.trim()));
 *                roleMenuMapper.insert(rm);
 *            }
 *        }
 *        return "分配成功";
 *
 * 【为什么必须 @Transactional】
 *   先删后插是两步操作。如果删完插入时出错（比如某个 menuId 格式不对），
 *   没有事务的话旧权限已经没了、新权限又没插上——角色变成"无任何权限"。
 *   加了 @Transactional，两步要么都成功要么都回滚。
 *   （@Transactional 要加在 public 方法上，Spring 的 AOP 代理才能拦截到）
 *
 * 【menuIds 的传递格式】
 *   前端 el-tree 勾选后拿到 id 数组 → 用 join(',') 拼成 "1,2,11" 字符串传过来。
 *   简单项目用逗号串；更规范的做法是后端收 List<Long>（@RequestParam List），
 *   但统一入口的 params 是 Map<String,String>，所以只能传字符串再拆。
 */
// TODO: 定义 RoleAssignMenuCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_ROLE_ASSIGN_MENU, permission = "system:role:list")
public class RoleAssignMenuCmd extends BaseCmd {
    private SysRoleMapper roleMapper;
    private SysRoleMenuMapper roleMenuMapper;
    public RoleAssignMenuCmd(SysRoleMapper roleMapper, SysRoleMenuMapper roleMenuMapper) {
        this.roleMapper=roleMapper;
        this.roleMenuMapper=roleMenuMapper;
    }
    @Override
    public void validate(Map<String,String> params) {
        requireLong(params,"roleId");
    }
    @Transactional
    public Object doCmd(Map<String,String> params){
        Long roleId = Long.parseLong(params.get("roleId"));
        Long tenantId = TenantContext.get();

        SysRole role = roleMapper.selectById(roleId);
        if (role != null && "super_admin".equals(role.getRoleKey()))
            throw new BizException(403, "不能修改超级管理员的权限");
        LambdaQueryWrapper<SysRoleMenu> w = new LambdaQueryWrapper<>();
            w.eq(SysRoleMenu::getRoleId, roleId).eq(SysRoleMenu::getTenantId, tenantId);
            roleMenuMapper.delete(w);

        String menuIds = params.get("menuIds");
            if (menuIds != null && !menuIds.isBlank()) {
                for (String id : menuIds.split(",")) {
                    SysRoleMenu rm = new SysRoleMenu();
                    rm.setTenantId(tenantId);
                    rm.setRoleId(roleId);
                    rm.setMenuId(Long.valueOf(id.trim()));
                    roleMenuMapper.insert(rm);
             }
         }
        return "分配成功";
    }
}
