package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 【平台 admin · 租户（商家/小区）】
 *
 * 对应 sys_tenant 表。注意这张表**没有 tenant_id 字段**——
 * 它是租户本身的定义，不属于任何租户，所以平台 admin 能看全部。
 */
@Data
@TableName("sys_tenant")
public class SysTenant {
    private Long id;
    private String tenantName;
    private String tenantCode;
    private Integer status;          // 1 正常 / 0 停用
    // 三端体系配额（2026-12-09）：平台 tenant 0 不受这两个上限约束
    private Integer maxUsers;        // 后台账号上限（sys_user）
    private Integer maxMembers;      // 业主上限（member_user）
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
