package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 【第 2 步进阶 · 审计日志实体】
 * 任务：与 sys_audit_log 表对应的实体类。
 */
// TODO: 定义 SysAuditLog
@Data
@TableName("sys_audit_log")
public class SysAuditLog {
    private Long id;
    private Long tenantId;
    private String serviceCode;
    /** 审计来源：local=本进程执行，proxy=网关转发 */
    private String source;
    private Long userId;
    private String username;
    private String params;
    private Long costMs;
    private Integer success;
    private String errorMsg;
    private String ip;
    private Date createdAt;
}
