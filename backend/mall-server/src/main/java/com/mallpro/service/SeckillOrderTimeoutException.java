package com.mallpro.service;

/**
 * 【第6期 D4 · 补单超时（统一类型）】
 *
 * 两种超时都用这个父类：
 *   - SeckillSqlTimeoutException：单条 SQL 3 秒超时（驱动抛 SQLTimeoutException）
 *   - 整体超时：查 + 插加起来超过 per-order-timeout-ms
 *
 * 为什么不能当"幂等命中"处理：超时意味着"不知道建没建成"，
 * 和"已经建过"是两回事。消费端要重试并保留 Pending，补偿端要重试或留差异。
 */
public class SeckillOrderTimeoutException extends RuntimeException {

    public SeckillOrderTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
