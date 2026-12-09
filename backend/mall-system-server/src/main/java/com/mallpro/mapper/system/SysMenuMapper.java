package com.mallpro.mapper.system;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.SysMenu;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 【C2 · 菜单 Mapper】
 * 菜单表的数据访问 + 查角色已分配的菜单 id。
 *  查所有菜单（弹窗树形展示用）：
 *      不用写——继承 BaseMapper 后用 selectList(wrapper) 加 tenant_id 条件即可，
 *      在 MenuListCmd 里用 LambdaQueryWrapper 实现。
 */
public interface SysMenuMapper extends BaseMapper<SysMenu>{
    //查某角色已分配的菜单 id 列表（回显勾选状态用）：
    @Select("SELECT m.id FROM sys_menu m " +
            "JOIN sys_role_menu rm ON m.id = rm.menu_id " +
            "WHERE rm.role_id = #{roleId} AND rm.tenant_id = #{tenantId} " +
            "AND m.deleted = 0")
    List<Long>queryMenuIdsByRole(Long roleId, Long tenantId);

}
