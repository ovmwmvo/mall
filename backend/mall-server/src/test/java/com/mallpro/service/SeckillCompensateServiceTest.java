package com.mallpro.service;

import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.mq.SeckillMqProducer;
import com.mallpro.mq.SeckillOrderMessage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

/**
 * 【第6期 D4 · 补偿修复验收】
 *
 * 场景一：人为制造"少卖"（Redis 记了 1002 抢到，但订单只有 1001），
 *         跑补偿后应补出 1002 的订单；再跑一次不应重复建单。
 * 场景二：制造一条 Pending 消息（以 stuck-consumer 身份读走但不 ACK），
 *         认领重放后订单应落库，Pending 清空。
 *
 * 用独立 spuId=999002，不碰压测数据。
 */
// 用独立的 Stream/消费组：其它测试类共享的 Spring 上下文里也有消费者在跑，
// 共用同一个 stream 会互相抢消息，导致故障注入时有时被"别的消费者"先处理掉。
@SpringBootTest(properties = {
        "mall.seckill.mq.stream-key=seckill:order:stream:compensate-test",
        "mall.seckill.mq.consumer-group=seckill-order-group-compensate-test",
        "mall.seckill.compensate.claim-min-idle-ms=0"
})
class SeckillCompensateServiceTest {

    private static final long SPU_ID = 999002L;
    private static final String STOCK_KEY = "seckill:stock:999002";
    private static final String USERS_KEY = "seckill:users:999002";

    @Autowired
    private SeckillCompensateService service;

    @Autowired
    private SeckillReconcileService reconcileService;

    @Autowired
    private SeckillMqProducer producer;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @MockitoSpyBean
    private SeckillOrderCreationService creationService;

    @Autowired
    private TradeOrderMapper orderMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SeckillCircuitBreaker circuitBreaker;

    @BeforeEach
    void setUp() {
        circuitBreaker.reset();   // 熔断是单例，用例之间必须隔离
        cleanData();
        jdbcTemplate.update("INSERT INTO seckill_activity " +
                "(tenant_id, spu_id, seckill_price, total_stock, start_time, end_time, status, created_at, deleted) " +
                "VALUES (0, ?, 199.00, 5, NOW(), NOW(), 1, NOW(), 0)", SPU_ID);
        redisTemplate.opsForValue().set(STOCK_KEY, "3");   // 已预减 2 件
        redisTemplate.opsForSet().add(USERS_KEY, "1001", "1002");
        insertOrder(1001L);
    }

    @AfterEach
    void tearDown() {
        cleanData();
    }

    @Test
    void shouldCreateMissingOrderAndBeIdempotent() {
        int fixed = service.compensate();
        assertTrue(fixed >= 1, "至少应补出一笔少卖订单");

        TradeOrder repaired = orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getSeckillKey, "999002_1002"));
        assertNotNull(repaired, "1002 的订单应被补建");
        assertEquals("1000", repaired.getState());
        assertEquals(0, new BigDecimal("199.00").compareTo(repaired.getTotalAmount()));

        assertFalse(reconcileService.reconcileOne(SPU_ID).hasIssue(), "补偿后账目应恢复一致");

        // 重放补偿：订单不能变多
        service.compensate();
        Long count = orderMapper.selectCount(new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getSeckillKey, "999002_1002"));
        assertEquals(1L, count, "补偿必须幂等");
    }

    @Test
    void shouldOpenCircuitWhenTimeoutsReachThreshold() {
        // 同一个用户连续超时到阈值 → 熔断打开 → 后面的用户被跳过
        // （这正是熔断要的效果：数据库整体不健康时别继续打）
        redisTemplate.opsForSet().add(USERS_KEY, "1003");
        doThrow(new SeckillSqlTimeoutException("injected timeout", new RuntimeException()))
                .when(creationService).createOrderIfAbsent(
                        argThat(m -> "999002_1002".equals(m.getSeckillKey())));
        try {
            service.compensate();
            assertEquals(SeckillCircuitBreaker.State.OPEN, circuitBreaker.state(),
                    "连续超时达到阈值应打开熔断");
            assertNull(orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                            .eq(TradeOrder::getSeckillKey, "999002_1003")),
                    "熔断打开后，后面的用户不应再打数据库");
            // 差异还在：reset 后下一轮能补回来，证明没丢
            circuitBreaker.reset();
            doCallRealMethod().when(creationService).createOrderIfAbsent(any());
            assertTrue(service.compensate() >= 1, "熔断恢复后差异应被补上");
        } finally {
            doCallRealMethod().when(creationService).createOrderIfAbsent(any());
            circuitBreaker.reset();
        }
    }

    @Test
    void shouldRetryOnTimeoutThenSucceed() {
        // 第一次超时、第二次成功：验证补偿端不是"一超时就丢差异"
        doThrow(new SeckillSqlTimeoutException("injected timeout", new RuntimeException()))
                .doCallRealMethod()
                .when(creationService).createOrderIfAbsent(
                        argThat(m -> "999002_1002".equals(m.getSeckillKey())));
        try {
            int fixed = service.compensate();
            assertTrue(fixed >= 1, "重试后应补单成功");
            assertNotNull(orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                            .eq(TradeOrder::getSeckillKey, "999002_1002")),
                    "第一次超时不应丢掉这笔差异，重试应补上");
        } finally {
            doCallRealMethod().when(creationService).createOrderIfAbsent(any());
        }
    }

    @Test
    void shouldStopWhenOutOfTime() {
        // 把时间预算压成 0：补偿一开始就应超时停下，绝不补单
        ReflectionTestUtils.setField(service, "maxDurationMs", 0L);
        try {
            assertEquals(0, service.compensate(), "超时后本轮不应补单");
            assertNull(orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                            .eq(TradeOrder::getSeckillKey, "999002_1002")),
                    "超时不应建单，剩余差异应留给下一轮");
        } finally {
            ReflectionTestUtils.setField(service, "maxDurationMs", 30000L);
        }

        // 恢复预算再跑一轮：幂等补单应从断点继续，证明超时不是把差异丢了
        assertTrue(service.compensate() >= 1);
        assertNotNull(orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getSeckillKey, "999002_1002")));
    }

    @Test
    void shouldClaimPendingMessage() throws InterruptedException {
        // 故障注入：让正常消费者建单时失败 3 次，消息自然留在 Pending（不 ACK）。
        // 比"停容器再手工 XREADGROUP"可靠——容器线程不一定能及时停下。
        doThrow(new RuntimeException("injected failure"))
                .when(creationService).createOrderIfAbsent(
                        argThat(m -> "999002_1003".equals(m.getSeckillKey())));

        RecordId sentId = null;
        try {
            SeckillOrderMessage message = SeckillOrderMessage.of(
                    SPU_ID, 1003L, 0L, "999002_1003", new BigDecimal("199.00"));
            sentId = producer.send(message);
            Thread.sleep(1000);   // 等消费者重试完，确认没建单

            assertNull(orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                            .eq(TradeOrder::getSeckillKey, "999002_1003")),
                    "注入故障后不应有这笔订单，消息应留在 Pending");

            // 故障恢复：让补偿重放走真实的建单逻辑
            doCallRealMethod().when(creationService).createOrderIfAbsent(any());

            int claimed = service.claimPendingMessages();
            assertTrue(claimed >= 1, "应认领至少一条 Pending 消息");

            TradeOrder order = orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                    .eq(TradeOrder::getSeckillKey, "999002_1003"));
            assertNotNull(order, "认领重放后订单应落库");
        } finally {
            doCallRealMethod().when(creationService).createOrderIfAbsent(any());
            if (sentId != null) {
                redisTemplate.opsForStream().acknowledge(
                        producer.getStreamKey(), producer.getConsumerGroup(), sentId);
                redisTemplate.opsForStream().delete(producer.getStreamKey(), sentId);
            }
        }
    }

    @Test
    void shouldSkipPendingClaimWhenCircuitOpen() throws InterruptedException {
        // 先造一条 Pending 消息
        doThrow(new RuntimeException("injected failure"))
                .when(creationService).createOrderIfAbsent(
                        argThat(m -> "999002_1003".equals(m.getSeckillKey())));
        RecordId sentId = null;
        try {
            sentId = producer.send(SeckillOrderMessage.of(
                    SPU_ID, 1003L, 0L, "999002_1003", new BigDecimal("199.00")));
            Thread.sleep(1000);

            // 打开熔断（直接记失败到阈值），此时认领应整条支路跳过
            circuitBreaker.recordFailure(new RuntimeException("1"));
            circuitBreaker.recordFailure(new RuntimeException("2"));
            circuitBreaker.recordFailure(new RuntimeException("3"));
            assertEquals(SeckillCircuitBreaker.State.OPEN, circuitBreaker.state());

            int claimed = service.claimPendingMessages();
            assertEquals(0, claimed, "熔断打开时不应认领任何消息");
            assertNull(orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                            .eq(TradeOrder::getSeckillKey, "999002_1003")),
                    "跳过的消息不应被建单");

            // 熔断恢复后消息还在 Pending，能正常认领补上
            doCallRealMethod().when(creationService).createOrderIfAbsent(any());
            circuitBreaker.reset();
            assertTrue(service.claimPendingMessages() >= 1, "恢复后应能认领到消息");
            assertNotNull(orderMapper.selectOne(new LambdaQueryWrapper<TradeOrder>()
                            .eq(TradeOrder::getSeckillKey, "999002_1003")),
                    "恢复后消息应被补单");
        } finally {
            doCallRealMethod().when(creationService).createOrderIfAbsent(any());
            circuitBreaker.reset();
            if (sentId != null) {
                redisTemplate.opsForStream().acknowledge(
                        producer.getStreamKey(), producer.getConsumerGroup(), sentId);
                redisTemplate.opsForStream().delete(producer.getStreamKey(), sentId);
            }
        }
    }

    private void insertOrder(Long userId) {
        jdbcTemplate.update("INSERT INTO trade_order " +
                "(tenant_id, order_no, user_id, total_amount, pay_amount, state, seckill_key, deleted) " +
                "VALUES (0, ?, ?, 199.00, 199.00, '1000', ?, 0)",
                java.util.UUID.randomUUID().toString().replace("-", ""), userId, "999002_" + userId);
    }

    private void cleanData() {
        jdbcTemplate.update("DELETE FROM trade_order WHERE seckill_key LIKE '999002_%'");
        jdbcTemplate.update("DELETE FROM seckill_activity WHERE spu_id = ?", SPU_ID);
        redisTemplate.delete(STOCK_KEY);
        redisTemplate.delete(USERS_KEY);
    }
}
