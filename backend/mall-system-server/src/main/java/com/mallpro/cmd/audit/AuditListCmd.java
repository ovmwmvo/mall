package com.mallpro.cmd.audit;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.PageResult;
import com.mallpro.common.PageResultUtil;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysAuditLog;
import com.mallpro.mapper.shared.AuditLogMapper;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.Map;

/**
 * 【平台 admin · 审计日志查询】
 *
 * sys_audit_log 已有 1000+ 条数据（AuditListener 异步写入），但一直没有查询入口。
 * 仅平台超管可查——审计日志含操作人、IP、请求参数，属于敏感数据。
 *
 * 支持：按 serviceCode / username / success 筛选，按日期范围（yyyy-MM-dd）筛选。
 * params 在 AppController 发布事件前已脱敏（password/token 等打码）。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.AUDIT_LIST, permission = "system:audit:list")
public class AuditListCmd extends BaseCmd {

    private final AuditLogMapper mapper;

    public AuditListCmd(AuditLogMapper mapper) { this.mapper = mapper; }

    @Override
    public void validate(Map<String, String> params) {
        requirePlatformAdmin();
        if (params.get("startDate") != null && !params.get("startDate").isBlank()) {
            parseDate(params.get("startDate"), "startDate");
        }
        if (params.get("endDate") != null && !params.get("endDate").isBlank()) {
            parseDate(params.get("endDate"), "endDate");
        }
        if (params.get("success") != null && !params.get("success").isBlank()) {
            int v = Integer.parseInt(params.get("success"));
            if (v != 0 && v != 1) throw new com.mallpro.common.BizException("success 只能是 0 或 1");
        }
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long pageNum = Long.parseLong(params.getOrDefault("pageNum", "1"));
        long pageSize = Long.parseLong(params.getOrDefault("pageSize", "10"));

        LambdaQueryWrapper<SysAuditLog> w = new LambdaQueryWrapper<>();
        String code = params.get("serviceCode");
        if (code != null && !code.isBlank()) w.eq(SysAuditLog::getServiceCode, code);
        String username = params.get("username");
        if (username != null && !username.isBlank()) w.like(SysAuditLog::getUsername, username);
        String success = params.get("success");
        if (success != null && !success.isBlank()) w.eq(SysAuditLog::getSuccess, Integer.parseInt(success));
        if (params.get("startDate") != null && !params.get("startDate").isBlank()) {
            w.ge(SysAuditLog::getCreatedAt, dateOf(params.get("startDate"), false));
        }
        if (params.get("endDate") != null && !params.get("endDate").isBlank()) {
            w.le(SysAuditLog::getCreatedAt, dateOf(params.get("endDate"), true));
        }
        w.orderByDesc(SysAuditLog::getId);
        return PageResultUtil.of(mapper.selectPage(new Page<>(pageNum, pageSize), w));
    }

    private Date parseDate(String value, String key) {
        try {
            return java.sql.Date.valueOf(LocalDate.parse(value));
        } catch (DateTimeParseException e) {
            throw new com.mallpro.common.BizException(key + " 格式应为 yyyy-MM-dd");
        }
    }

    /** endDate 取当天 23:59:59，否则只覆盖 00:00:00 会漏一整天。 */
    private Date dateOf(String value, boolean endOfDay) {
        LocalDate d = LocalDate.parse(value);
        LocalDateTime t = endOfDay ? d.atTime(23, 59, 59) : d.atStartOfDay();
        return Date.from(t.atZone(java.time.ZoneId.systemDefault()).toInstant());
    }
}
