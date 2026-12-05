package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 【C2 · 角色-菜单关联实体】
 *
 * 任务：与 sys_role_menu 表对应的实体类。这张表只有四列，没有 deleted/时间字段。
 *
 * 提示：字段照表结构写：
 *   Long id, Long tenantId, Long roleId, Long menuId
 *
 * 加 @Data + @TableName("sys_role_menu")。
 *
 * 这张表是"纯关联表"——只记录"哪个角色有哪些菜单"，没有业务含义。
 * 分配菜单权限就是增删这张表的行。
 */
// TODO: 定义 SysRoleMenu
@Data
@TableName("sys_role_menu")
public class SysRoleMenu {
    private Long id;
    private Long tenantId;
    private Long roleId;
    private Long menuId;
}
