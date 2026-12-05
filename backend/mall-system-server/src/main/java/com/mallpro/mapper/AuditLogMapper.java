package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.SysAuditLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 【第 2 步进阶 · 审计日志 Mapper】
 *
 * 任务：审计日志的 Mapper，只要继承 BaseMapper 白送 insert。
 *
 * 提示：
 *   @Mapper + extends BaseMapper<SysAuditLog>，不需要写任何方法。
 *   BaseMapper 提供了 insert/selectById/selectList 等通用方法。
 */
// TODO: 定义 AuditLogMapper
@Mapper
public interface AuditLogMapper extends BaseMapper<SysAuditLog>{
}
