package com.mallpro.event;

import com.mallpro.entity.SysAuditLog;
import com.mallpro.mapper.shared.AuditLogMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 【第 2 步进阶 · 审计监听器】
 *
 * 任务：监听 RequestEvent，异步把请求信息写进 sys_audit_log。
 *
 * 提示：
 *   1. @Slf4j + @Component，构造器注入 AuditLogMapper。
 *   2. 方法上加 @EventListener + @Async：
 *        public void onEvent(RequestEvent e) { ... }
 *   3. 方法体：new SysAuditLog()，set 各字段（serviceCode、params 转 JSON 字符串、
 *      costMs = System.currentTimeMillis() - e.getStart()、tenantId/userId/username 从事件取、
 *      success = 1），然后 auditLogMapper.insert(log)。
 *   4. 用 JSON 工具把 params Map 转字符串：Jackson 的 ObjectMapper.writeValueAsString()
 *      或直接 params.toString()（简单版）。
 *
 * @Async 让审计不阻塞主请求；但异步线程读不到 ThreadLocal，
 * 所以 tenantId 等必须从事件对象里取（这就是为什么 RequestEvent 要带这些字段）。
 * 注意：@Async 生效需要在启动类上加 @EnableAsync——填这个之前先去 App.java 补上。
 */
// TODO: 定义 AuditListener
@Component
@Slf4j
public class AuditListener {
    private final AuditLogMapper auditLogMapper;

    public AuditListener(AuditLogMapper auditLogMapper) {
        this.auditLogMapper = auditLogMapper;
    }

    @Async
    @EventListener
    public void onEvent(RequestEvent e){
        SysAuditLog log = new SysAuditLog();
        log.setServiceCode(e.getServiceCode());
        log.setSource(e.getAuditSource());   // local=本地执行 / proxy=网关转发（第 10 期）
        log.setParams(e.getParams() == null ? null : e.getParams().toString());
        log.setCostMs(System.currentTimeMillis() - e.getStart());
        log.setTenantId(e.getTenantId());
        log.setUserId(e.getUserId());
        log.setUsername(e.getUsername());
        log.setSuccess(1);
        auditLogMapper.insert(log);
    }
}
