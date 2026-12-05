package com.mallpro.event;

import lombok.Data;

import java.util.Map;

/**
 * 【第 2 步进阶 · 请求事件】
 *
 * 任务：定义一个事件对象，装一次请求的信息，供审计/性能监听器消费。
 *
 * 提示：
 *   1. @Data。
 *   2. 字段：Object source（事件源）、String serviceCode、Map<String,String> params、
 *      long start（开始时间毫秒）、Long tenantId、Long userId、String username。
 *   3. 构造器：把上面这些字段都传进去。
 *
 * 为什么要传 tenantId/userId 快照：监听器是 @Async 异步执行的，跑在别的线程上，
 * 读不到原线程的 ThreadLocal——所以必须在发布事件时把值取出来装进事件对象传过去。
 * 这是你原项目踩过的坑（README 踩坑记录里有）。
 */
// TODO: 定义 RequestEvent
@Data
public class RequestEvent {
    private Object source;
    private String serviceCode;
    private Map<String,String> params;
    private long start;
    private Long tenantId;
    private Long userId;
    private String username;
    /** 审计来源：local=本进程执行；proxy=网关转发（第 10 期双进程） */
    private String auditSource = "local";

    public RequestEvent(Object source, String serviceCode, Map<String,String> params,
                        long start, Long tenantId, Long userId, String username) {
        this.source = source;
        this.serviceCode = serviceCode;
        this.params = params;
        this.start = start;
        this.tenantId = tenantId;
        this.userId = userId;
        this.username = username;
    }

    /** 网关转发场景：标记 auditSource=proxy，避免与执行方的 local 记录混淆。 */
    public RequestEvent asProxy() {
        this.auditSource = "proxy";
        return this;
    }
}
