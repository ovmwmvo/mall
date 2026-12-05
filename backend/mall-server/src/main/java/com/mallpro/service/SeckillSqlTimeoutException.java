package com.mallpro.service;

/**
 * 【第6期 D4 · 建单 SQL 超时】
 *
 * 和"超时就跳过"的普通失败不一样：SQL 超时意味着我们不知道这条单到底建没建成。
 * 所以不能像幂等命中那样返回 false（消费端会 ACK，消息就丢了），
 * 必须抛出来让消费端重试、让补偿任务重试后继续处理下一个人。
 * 它是 SeckillOrderTimeoutException 的子类，补偿端统一 catch 父类即可。
 */
public class SeckillSqlTimeoutException extends SeckillOrderTimeoutException {

    public SeckillSqlTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
