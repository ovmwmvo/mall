package com.mallpro.cmd.system;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysMenu;
import com.mallpro.mapper.system.SysMenuMapper;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 【C2 · 菜单列表（分配弹窗用）】
 *
 * 任务：返回所有菜单，给前端 el-tree 勾选。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.SYSTEM_MENU_LIST, permission = "system:menu:list")
 *      extends BaseCmd，构造器注入 SysMenuMapper。
 *   2. validate：requireLogin()
 *   3. doCmd：
 *        LambdaQueryWrapper<SysMenu> w = new LambdaQueryWrapper<>();
 *        w.eq(SysMenu::getTenantId, TenantContext.get());   // 只查当前租户的菜单
 *        w.eq(SysMenu::getStatus, 1);                        // 只查启用的
 *        w.orderByAsc(SysMenu::getParentId).orderByAsc(SysMenu::getSort);
 *        List<SysMenu> menus = menuMapper.selectList(w);
 *        return menus;
 *
 * 注意：这里返回**平铺列表**，不在这里拼树——前端拿 parent_id 自己拼 el-tree。
 * 拼树是展示逻辑，放前端更灵活（展开/折叠/勾选都是前端状态）。
 *
 * 数据库里菜单 tenant_id=0（平台级），商户租户 1 查自己的菜单会查不到——
 * 这是刻意的设计：菜单是平台资源，商户用平台的菜单定义。如果测试商户登录时
 * 菜单弹窗为空，可以把 wrapper 改成查 tenant_id=0，或同时查 0 和当前租户。
 */
// TODO: 定义 MenuListCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_MENU_LIST,permission = "system:menu:list")
public class MenuListCmd extends BaseCmd{
    private SysMenuMapper menuMapper;
    public MenuListCmd(SysMenuMapper menuMapper) {
        this.menuMapper=menuMapper;
    }
    @Override
    public void validate(Map<String,String>params){
        requireLogin();
    }

    public Object doCmd(Map<String,String>params){
        LambdaQueryWrapper<SysMenu> w = new LambdaQueryWrapper<>();
        // 菜单是平台资源，全库 tenant_id=0；不能按当前租户过滤，否则商户登录查空。
        // 租户隔离在"角色→菜单"这层（sys_role_menu 带 tenant_id），菜单定义本身全局共享。
        w.eq(SysMenu::getTenantId, 0L);
        w.eq(SysMenu::getStatus,1);
        w.orderByAsc(SysMenu::getParentId).orderByAsc(SysMenu::getSort);
        List<SysMenu>menus = menuMapper.selectList(w);
        return  menus;
    }

}
