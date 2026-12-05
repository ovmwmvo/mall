package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 【C2 · 角色实体】
 *
 * 任务：与 sys_role 表对应的实体类。
 *
 * 提示：字段照表结构写（对照 DESC sys_role 的结果）：
 *   Long id, Long tenantId, String roleName, String roleKey,
 *   Integer sort, Integer status, String remark,
 *   Date createdAt, Date updatedAt, Integer deleted
 *
 * 加 @Data + @TableName("sys_role")。
 *
 * 注意：role_key 是角色标识（如 normal_user），程序里靠它判断权限，
 * 不是靠 role_name（那是给人看的中文名）。
 */
// TODO: 定义 SysRole
@Data
@TableName("sys_role")
public class SysRole {
    private Long id;
    private Long tenantId;
    private String roleName;
    private String roleKey;
    private Integer sort;
    private Integer status;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
