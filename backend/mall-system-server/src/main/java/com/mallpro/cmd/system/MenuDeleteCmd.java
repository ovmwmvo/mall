package com.mallpro.cmd.system;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysMenu;
import com.mallpro.entity.SysRoleMenu;
import com.mallpro.mapper.system.SysMenuMapper;
import com.mallpro.mapper.system.SysRoleMenuMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 【平台 admin · 删除菜单】
 *
 * 删除规则（防孤儿 + 防误删）：
 *   1. 有子菜单 → 拒绝，避免父节点消失后子节点成为孤儿树；
 *      要删先删叶子，自底向上。
 *   2. 已分配给角色的关联 → 一并清理，避免 sys_role_menu 指向不存在的菜单
 *      （queryMenuIdsByRole 有 JOIN sys_menu deleted=0，不清会出现"勾选回显不出来"的幽灵授权）。
 *   3. 逻辑删除（yml 配的 deleted 字段），数据还在表里，可追溯。
 *
 * 两步写操作必须 @Transactional：删菜单 + 清关联，要么都成要么都回滚。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_MENU_DELETE, permission = "system:menu:list")
public class MenuDeleteCmd extends BaseCmd {

    private final SysMenuMapper menuMapper;
    private final SysRoleMenuMapper roleMenuMapper;

    public MenuDeleteCmd(SysMenuMapper menuMapper, SysRoleMenuMapper roleMenuMapper) {
        this.menuMapper = menuMapper;
        this.roleMenuMapper = roleMenuMapper;
    }

    @Override
    public void validate(Map<String, String> params) {
        requirePlatformAdmin();
        requireLong(params, "id");
    }

    @Override
    @Transactional
    public Object doCmd(Map<String, String> params) {
        long id = Long.parseLong(params.get("id"));
        SysMenu menu = menuMapper.selectById(id);
        if (menu == null) {
            throw new BizException("菜单不存在");
        }

        // 有子节点不让删
        LambdaQueryWrapper<SysMenu> child = new LambdaQueryWrapper<>();
        child.eq(SysMenu::getParentId, id).eq(SysMenu::getDeleted, 0);
        if (menuMapper.selectCount(child) > 0) {
            throw new BizException("存在子菜单，请先删除下级菜单");
        }

        // 清理角色-菜单关联（先清关联再删菜单）
        LambdaQueryWrapper<SysRoleMenu> rm = new LambdaQueryWrapper<>();
        rm.eq(SysRoleMenu::getMenuId, id);
        roleMenuMapper.delete(rm);

        menuMapper.deleteById(id);
        return "删除成功";
    }
}
