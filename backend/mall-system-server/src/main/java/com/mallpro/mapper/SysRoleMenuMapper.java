package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.SysRoleMenu;
import org.apache.ibatis.annotations.Mapper;

/**
 * 【C2 · 角色-菜单关联 Mapper】
 *
 * 任务：角色分配菜单用的数据访问，继承 BaseMapper 就有 delete(wrapper)/insert。
 *
 * 提示：@Mapper + extends BaseMapper<SysRoleMenu>，不需要写任何方法——
 *   RoleAssignMenuCmd 里用 delete(wrapper) 批量删旧关联、insert(rm) 插新关联，
 *   都是 BaseMapper 白送的。
 */
// TODO: 定义 SysRoleMenuMapper
@Mapper
public interface SysRoleMenuMapper extends BaseMapper<SysRoleMenu> {
}
