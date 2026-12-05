package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 【C2 · 菜单实体】
 *
 * 任务：与 sys_menu 表对应的实体类。
 *
 * 提示：字段照表结构写：
 *   Long id, Long tenantId, Long parentId, String menuName, String menuType,
 *   String path, String component, String permission, String icon,
 *   Integer sort, Integer visible, Integer status,
 *   Date createdAt, Date updatedAt, Integer deleted
 *
 * 加 @Data + @TableName("sys_menu")。
 *
 * 关键字段：
 *   - parentId：父菜单 id，0 表示顶层（目录）——这是树形结构的基础
 *   - menuType：M目录 / C菜单 / F按钮
 *   - permission：权限码，如 goods:list，和 @MiniCmd.permission 对应
 */
// TODO: 定义 SysMenu
@Data
@TableName("sys_menu")
public class SysMenu {
    private Long id;
    private Long tenantId;
    private Long parentId;
    private String menuName;
    private String menuType;
    private String path;
    private String component;
    private String permission;
    private String icon;
    private Integer sort;
    private Integer visible;
    private Integer status;
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
