package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysRole;
import com.mallpro.mapper.system.SysMenuMapper;
import com.mallpro.mapper.system.SysRoleMapper;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 【C2 · 查角色已分配的菜单 id】
 * 任务：给前端"分配权限"弹窗回显勾选状态——打开弹窗时先查这个角色已经勾了哪些菜单。
 * 这个文件是直接写好的完整版（不是练习骨架），因为它是前端的支撑接口，
 * 逻辑很简单：复用 SysMenuMapper.queryMenuIdsByRole() 一条 SQL。
 * 请求：GET /app/system:role:menuIds?roleId=3
 * 返回：R.ok([11, 21]) —— 菜单 id 列表，前端 el-tree 用 setCheckedKeys 回显
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_ROLE_MENU_IDS, permission = "system:role:list")
public class RoleMenuIdsCmd extends BaseCmd {

    private final SysMenuMapper menuMapper;
    private final SysRoleMapper roleMapper;

    public RoleMenuIdsCmd(SysMenuMapper menuMapper, SysRoleMapper roleMapper) {
        this.menuMapper = menuMapper;
        this.roleMapper = roleMapper;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLong(params, "roleId");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Long roleId = Long.valueOf(params.get("roleId"));
        // 【A01 归属覆盖】查别租户角色统一 404，不泄露存在性
        SysRole role = roleMapper.selectById(roleId);
        if (role == null) throw new BizException(404, "角色不存在");
        requireSameTenant(role.getTenantId(), "角色不存在");
        List<Long> menuIds = menuMapper.queryMenuIdsByRole(roleId, TenantContext.get());
        return menuIds;
    }
}
