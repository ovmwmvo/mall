package com.mallpro.service;

import com.mallpro.entity.SeckillActivity;
import com.mallpro.mapper.SeckillActivityMapper;
import com.mallpro.mq.SeckillStreamRegistry;
import com.mallpro.mq.SeckillOrderConsumer;
import com.mallpro.mq.SeckillOrderMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 【第6期 D4 · 补偿修复】
 *
 * 对账发现不一致后做两件事：
 *   ① missingUserIds（Redis 说抢到了却没订单）→ 补建订单
 *      复用 D3 的幂等建单服务，重复执行不会产生第二单。
 *   ② Pending 消息（消费失败没 ACK）→ XCLAIM 认领后重放
 *      超过最大投递次数就标记死信，等人工处理，避免无限重试。
 *
 * 多卖 / 库存账不平 / 超卖不自动改数据（风险太大），只打 ERROR 日志告警，
 * 由人来决定是回补库存还是修单。
 *
 * 【为什么补偿任务和对账任务分开】
 *   对账负责"看"，补偿负责"修"。分开后可以先只开对账观察一段时间，
 *   确认误报率可接受再开自动修复；出问题也容易定位是哪一步写错了。
 */
@Slf4j
@Service
public class SeckillCompensateService {

    private static final String CLAIMER = "seckill-reconciler";

    private final SeckillReconcileService reconcileService;
    private final SeckillActivityMapper activityMapper;
    private final SeckillOrderCreationService creationService;
    private final SeckillOrderConsumer consumer;
    private final SeckillStreamRegistry streamRegistry;
    private final StringRedisTemplate redisTemplate;
    private final SeckillCircuitBreaker circuitBreaker;

    /** /job/health 用：累计轮次、上轮时间、上轮修复数。 */
    private final java.util.concurrent.atomic.AtomicLong runCount = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong lastRunAt = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong lastFixedCount = new java.util.concurrent.atomic.AtomicLong();

    @Value("${mall.seckill.compensate.claim-min-idle-ms:60000}")
    private long claimMinIdleMs = 60000;

    @Value("${mall.seckill.compensate.max-deliveries:5}")
    private long maxDeliveries = 5;

    /**
     * 单轮补偿最长运行时间（毫秒）。到点就停，剩下的差异交给下一轮——
     * 因为补单幂等，下一轮不会重复建单。防止数据库卡顿时任务线程一直占着。
     */
    @Value("${mall.seckill.compensate.max-duration-ms:30000}")
    private long maxDurationMs = 30000;

    /** 单笔补单超时后在本地重试几次（不含首次）。耗尽才留给下一轮，避免一超时就丢差异。 */
    @Value("${mall.seckill.compensate.max-retry:2}")
    private int maxRetry = 2;

    /** 两次重试之间的退避毫秒数，给数据库一点恢复时间。 */
    @Value("${mall.seckill.compensate.retry-backoff-ms:200}")
    private long retryBackoffMs = 200;

    public SeckillCompensateService(SeckillReconcileService reconcileService,
                                    SeckillActivityMapper activityMapper,
                                    SeckillOrderCreationService creationService,
                                    SeckillOrderConsumer consumer,
                                    SeckillStreamRegistry streamRegistry,
                                    StringRedisTemplate redisTemplate,
                                    SeckillCircuitBreaker circuitBreaker) {
        this.reconcileService = reconcileService;
        this.activityMapper = activityMapper;
        this.creationService = creationService;
        this.consumer = consumer;
        this.streamRegistry = streamRegistry;
        this.redisTemplate = redisTemplate;
        this.circuitBreaker = circuitBreaker;
    }

    /** 默认对账后 2 分钟再补偿，给正常消费留足时间。 */
    @Scheduled(fixedDelayString = "${mall.seckill.compensate.interval-ms:120000}",
            initialDelayString = "${mall.seckill.compensate.initial-delay-ms:120000}")
    public void scheduledCompensate() {
        int fixed = compensate();
        runCount.incrementAndGet();
        lastRunAt.set(System.currentTimeMillis());
        lastFixedCount.set(fixed);
        if (fixed > 0) {
            log.warn("秒杀补偿任务修复了 {} 处不一致", fixed);
        }
    }

    /** 手动/定时入口，返回本轮修复数量。整轮带时间预算，超时立即收尾。 */
    public int compensate() {
        int fixed = 0;
        long deadline = System.currentTimeMillis() + maxDurationMs;
        for (ReconcileResult result : reconcileService.reconcileAll()) {
            if (System.currentTimeMillis() >= deadline) {
                log.warn("补偿本轮超时（{}ms），剩余差异交给下一轮", maxDurationMs);
                break;
            }
            fixed += compensateMissingOrders(result, deadline);
            warnOtherIssues(result);
        }
        if (System.currentTimeMillis() < deadline) {
            fixed += claimPendingMessages(deadline);
        } else {
            log.warn("补偿本轮已超时，跳过 Pending 认领");
        }
        return fixed;
    }

    /** 补建少卖订单：每个 missingUser 建一单，天然幂等可重放；带时间预算防卡死。 */
    private int compensateMissingOrders(ReconcileResult result, long deadline) {
        if (result.getMissingUserIds().isEmpty()) {
            return 0;
        }
        SeckillActivity activity = activityMapper.findBySpuId(result.getSpuId());
        if (activity == null) {
            log.error("补单失败：活动不存在，spuId={}", result.getSpuId());
            return 0;
        }

        int created = 0;
        for (Long userId : result.getMissingUserIds()) {
            // 每处理一个人检查一次时间：到点就停，不把线程耗在超长列表上
            if (System.currentTimeMillis() >= deadline) {
                log.warn("补单超时：已补 {} 条，本活动剩余 {} 条留给下一轮",
                        created, result.getMissingUserIds().size() - created);
                break;
            }
            String seckillKey = result.getSpuId() + "_" + userId;

            // 熔断打开时直接跳过这个人：不再打数据库，差异留在对账结果里等下一轮
            if (!circuitBreaker.allowRequest()) {
                log.warn("补单熔断中，跳过 seckillKey={}（状态={}）", seckillKey, circuitBreaker.state());
                continue;
            }

            SeckillOrderMessage message = SeckillOrderMessage.of(
                    result.getSpuId(), userId, activity.getTenantId(),
                    seckillKey, activity.getSeckillPrice());

            // 超时先本地重试几次，而不是直接丢差异；每次重试前都看整轮 deadline
            for (int attempt = 0; attempt <= maxRetry; attempt++) {
                if (System.currentTimeMillis() >= deadline) {
                    log.warn("补单重试遇整轮超时，seckillKey={} 留给下一轮", seckillKey);
                    break;
                }
                try {
                    if (creationService.createOrderIfAbsent(message)) {
                        created++;
                        log.warn("补建秒杀订单：spuId={}, userId={}, orderNo={}",
                                result.getSpuId(), userId, message.getOrderNo());
                    }
                    circuitBreaker.recordSuccess();   // 含幂等命中：数据库是通的
                    break;                       // 成功（含幂等命中）就跳出重试
                } catch (SeckillOrderTimeoutException e) {
                    circuitBreaker.recordFailure(e);
                    if (attempt == maxRetry) {
                        log.error("补单重试 {} 次仍超时，seckillKey={} 留给下一轮", maxRetry, seckillKey);
                        break;
                    }
                    log.warn("补单超时，第 {}/{} 次重试：seckillKey={}（熔断={}）",
                            attempt + 1, maxRetry, seckillKey, circuitBreaker.state());
                    try {
                        Thread.sleep(retryBackoffMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        log.warn("补单重试被中断，seckillKey={} 留给下一轮", seckillKey);
                        break;
                    }
                }
            }
        }
        return created;
    }

    /** 多卖、库存不平、超卖：只告警不自动改数据。 */
    private void warnOtherIssues(ReconcileResult result) {
        if (!result.getExtraUserIds().isEmpty()) {
            log.error("发现多卖订单（有单无 Redis 记录），需人工核对：{}", result);
        }
        if (result.getStockGap() != null && result.getStockGap() != 0) {
            log.error("发现库存账目不平，需人工核对：{}", result);
        }
        if (result.isOverSold()) {
            log.error("发现超卖，需人工核对：{}", result);
        }
    }

    /**
     * 认领卡住的 Pending 消息并交给消费端重放。
     * 只认领"空闲够久"且"重试次数没超限"的消息，避免反复抢正在处理的消息。
     */
    public int claimPendingMessages() {
        return claimPendingMessages(System.currentTimeMillis() + maxDurationMs);
    }

    /** 带时间预算的版本：筛选和重放都检查 deadline，避免卡在卡住的消息上。 */
    public int claimPendingMessages(long deadline) {
        // 熔断打开时整条支路跳过：连 XCLAIM 都不做，消息留在原 consumer 名下，
        // 不会被"认领了却没重放"白白推迟下次认领时间。
        if (circuitBreaker.state() == SeckillCircuitBreaker.State.OPEN) {
            log.warn("补单熔断打开，跳过 Pending 认领（状态={}），消息留在 Pending", circuitBreaker.state());
            return 0;
        }

        StreamOperations<String, String, String> ops = redisTemplate.opsForStream();
        PendingMessages pending = ops.pending(
                streamRegistry.getStreamKey(), streamRegistry.getConsumerGroup(), Range.unbounded(), 100);

        List<RecordId> ids = new ArrayList<>();
        for (PendingMessage message : pending) {
            if (System.currentTimeMillis() >= deadline) {
                break;
            }
            long idle = message.getElapsedTimeSinceLastDelivery().toMillis();
            if (idle < claimMinIdleMs) {
                continue;
            }
            if (message.getTotalDeliveryCount() >= maxDeliveries) {
                log.error("消息重试次数超限，标记死信待人工处理：{}", message);
                continue;
            }
            ids.add(message.getId());
        }
        if (ids.isEmpty()) {
            return 0;
        }

        List<MapRecord<String, String, String>> claimed = ops.claim(
                streamRegistry.getStreamKey(), streamRegistry.getConsumerGroup(), CLAIMER,
                Duration.ofMillis(claimMinIdleMs), ids.toArray(new RecordId[0]));
        int replayed = 0;
        for (MapRecord<String, String, String> record : claimed) {
            if (System.currentTimeMillis() >= deadline) {
                log.warn("重放超时：已重放 {} 条，剩余 {} 条已认领消息留给下一轮",
                        replayed, claimed.size() - replayed);
                break;
            }
            // 每条重放前也问熔断：可能重放到一半时补单支路把熔断打开了
            if (!circuitBreaker.allowRequest()) {
                log.warn("重放时熔断打开，recordId={} 留在 Pending 等下一轮", record.getId());
                break;
            }
            log.warn("认领 Pending 消息并重放：recordId={}", record.getId());
            boolean ok = consumer.onMessageWithResult(record);
            if (ok) {
                circuitBreaker.recordSuccess();   // 建单成功并 ACK，数据库是通的
            } else {
                circuitBreaker.recordFailure(new RuntimeException("Pending 重放失败：" + record.getId()));
            }
            replayed++;
        }
        return replayed;
    }

    public long getRunCount() {
        return runCount.get();
    }

    public long getLastRunAt() {
        return lastRunAt.get();
    }

    public long getLastFixedCount() {
        return lastFixedCount.get();
    }

    public SeckillCircuitBreaker getCircuitBreaker() {
        return circuitBreaker;
    }
}
