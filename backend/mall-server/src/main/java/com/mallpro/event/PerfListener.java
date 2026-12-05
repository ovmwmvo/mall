package com.mallpro.event;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 【第 2 步进阶 · 性能监听器】
 *
 * 任务：监听同一个 RequestEvent，打印耗时——展示"一个事件多个监听器"的可插拔性。
 *
 * 提示：
 *   1. @Slf4j + @Component。
 *   2. 方法加 @EventListener + @Async：
 *        public void onEvent(RequestEvent e) {
 *            log.info("【性能】{} 耗时 {}ms", e.getServiceCode(), System.currentTimeMillis() - e.getStart());
 *        }
 *
 * 这个类和 AuditListener 监听同一个事件，各干各的（一个写库、一个打日志）。
 * 这就是事件机制的价值：新增一种处理逻辑，只要再加一个监听器，不用改 AppController。
 * 想验证可插拔性：把 @EventListener 注释掉，审计就没了，主流程完全不受影响。
 */
// TODO: 定义 PerfListener
@Component
@Slf4j
public class PerfListener {
    @Async
    @EventListener
    public void onEvent(RequestEvent e){
        log.info("【性能】{}耗时{}ms", e.getServiceCode(),
                System.currentTimeMillis() - e.getStart());
    }
}
