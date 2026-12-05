package com.mallpro.service;

import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.mq.SeckillOrderMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.SQLTimeoutException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 【第6期 D3/D4 · 幂等建单服务】
 *
 * 把"把一条抢购消息变成订单"的逻辑抽出来，供两处复用：
 *   - D3 正常消费：SeckillOrderConsumer
 *   - D4 补偿修复：SeckillCompensateService 对 missingUserIds 补单
 *
 * 两处共用同一份幂等逻辑，才能保证"正常链路"和"补偿链路"行为一致——
 * 否则补偿本身可能建出重复订单，越修越乱。
 *
 * 三层超时保护：
 *   ① 整轮补偿预算（SeckillCompensateService 的 max-duration-ms）
 *   ② 单笔补单整体超时（本类 per-order-timeout-ms，包住"查+插"两步）
 *   ③ 单条 SQL 超时（Mapper 的 @Options(timeout=3)，JDBC Statement 级）
 *
 * 隔离：supplyAsync 显式传 seckillOrderExecutor（专用池），不用 JVM 公共 ForkJoinPool，
 * 防止一批卡住的 SQL 把无关异步任务也拖垮；池满直接拒绝，当超时异常交给上层重试。
 *
 * 注意：orTimeout 只让"调用方"及时返回，底层 SQL 线程可能还在跑。
 * 这不是问题——建单幂等（先查 + 唯一键），晚到的那笔即使成功也只会有一单。
 */
@Slf4j
@Service
public class SeckillOrderCreationService {

    private final TradeOrderMapper orderMapper;
    private final Executor orderExecutor;

    @Value("${mall.seckill.compensate.per-order-timeout-ms:5000}")
    private long perOrderTimeoutMs = 5000;

    public SeckillOrderCreationService(TradeOrderMapper orderMapper,
                                       @Qualifier("seckillOrderExecutor") Executor orderExecutor) {
        this.orderMapper = orderMapper;
        this.orderExecutor = orderExecutor;
    }

    /**
     * @return true = 本次真的建了单；false = 订单已存在（幂等跳过）
     * @throws SeckillOrderTimeoutException 超时——不知道建没建成，不能当成功
     */
    public boolean createOrderIfAbsent(SeckillOrderMessage message) {
        return createOrderIfAbsent(message, perOrderTimeoutMs);
    }

    /** 带显式超时预算的版本，测试里可以传极小值验证超时路径。 */
    public boolean createOrderIfAbsent(SeckillOrderMessage message, long timeoutMs) {
        try {
            return CompletableFuture
                    .supplyAsync(() -> doCreate(message), orderExecutor)   // 专用池，不用公共池
                    .orTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .join();
        } catch (RejectedExecutionException e) {
            // 池满/已关闭：等价于"这单暂时建不了"，按超时路径让上层重试
            log.warn("补单线程池拒绝任务，seckillKey={}", message.getSeckillKey());
            throw new SeckillOrderTimeoutException("补单线程池拒绝任务：" + message.getSeckillKey(), e);
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            // 并发重试时两边都查不到、其中一边先插成功，另一边会撞唯一键——幂等成立
            if (cause instanceof DuplicateKeyException) {
                return false;
            }
            if (cause instanceof SeckillOrderTimeoutException) {
                throw (SeckillOrderTimeoutException) cause;
            }
            if (isTimeout(e)) {
                log.warn("补单整体超时：seckillKey={}, timeoutMs={}", message.getSeckillKey(), timeoutMs);
                throw new SeckillOrderTimeoutException(
                        "补单整体超时：" + message.getSeckillKey(), e);
            }
            throw e;
        }
    }

    /** 真正的建单逻辑：查 + 插两步，每步都有 3 秒语句超时。 */
    private boolean doCreate(SeckillOrderMessage message) {
        try {
            TradeOrder exists = orderMapper.selectBySeckillKeyWithTimeout(message.getSeckillKey());
            if (exists != null) {
                return false;
            }

            TradeOrder order = new TradeOrder();
            order.setTenantId(message.getTenantId());
            order.setOrderNo(message.getOrderNo());
            order.setUserId(message.getUserId());
            order.setUserType(message.getUserType() == null ? "admin" : message.getUserType());
            BigDecimal amount = message.getTotalAmount() == null ? BigDecimal.ZERO : message.getTotalAmount();
            order.setTotalAmount(amount);
            order.setPayAmount(amount);
            order.setState("1000");
            order.setSeckillKey(message.getSeckillKey());
            orderMapper.insertWithTimeout(order);
            return true;
        } catch (DuplicateKeyException e) {
            return false;              // 并发补单幂等命中
        } catch (RuntimeException e) {
            if (isTimeout(e)) {
                log.warn("建单 SQL 超时，seckillKey={}", message.getSeckillKey());
                throw new SeckillSqlTimeoutException("建单 SQL 超时：" + message.getSeckillKey(), e);
            }
            throw e;
        }
    }

    /** 驱动抛 SQLTimeoutException，Spring 可能翻译成 QueryTimeoutException；整体超时是 TimeoutException。 */
    private boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLTimeoutException || t instanceof QueryTimeoutException
                    || t instanceof TimeoutException || t instanceof SeckillOrderTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
