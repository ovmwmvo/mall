package com.mallpro.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【第6期 D4 · 对账检测验收】
 *
 * 用独立的测试活动（spuId=999001）人为制造不一致：
 *   活动总库存 3，Redis 库存 1，幂等集合 {1001,1002}，订单只有 1001。
 * 此时应检出"少卖用户 1002"。
 * 再补一条 1002 的订单 → 应该全部一致。
 * 最后把 Redis 库存改成 3 → 应检出库存账目不平（补偿过头）。
 */
@SpringBootTest
class SeckillReconcileServiceTest {

    private static final long SPU_ID = 999001L;
    private static final String STOCK_KEY = "seckill:stock:999001";
    private static final String USERS_KEY = "seckill:users:999001";

    @Autowired
    private SeckillReconcileService service;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM trade_order WHERE seckill_key LIKE '999001_%'");
        jdbcTemplate.update("DELETE FROM seckill_activity WHERE spu_id = ?", SPU_ID);
        jdbcTemplate.update("INSERT INTO seckill_activity " +
                "(tenant_id, spu_id, seckill_price, total_stock, start_time, end_time, status, created_at, deleted) " +
                "VALUES (0, ?, 199.00, 3, NOW(), NOW(), 1, NOW(), 0)", SPU_ID);
        redisTemplate.opsForValue().set(STOCK_KEY, "1");   // 已预减 2 件
        redisTemplate.delete(USERS_KEY);
        redisTemplate.opsForSet().add(USERS_KEY, "1001", "1002");
        insertOrder(1001L);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM trade_order WHERE seckill_key LIKE '999001_%'");
        jdbcTemplate.update("DELETE FROM seckill_activity WHERE spu_id = ?", SPU_ID);
        redisTemplate.delete(STOCK_KEY);
        redisTemplate.delete(USERS_KEY);
    }

    @Test
    void shouldDetectMissingOrder() {
        ReconcileResult result = service.reconcileOne(SPU_ID);

        assertNotNull(result);
        assertEquals(3, result.getTotalStock());
        assertEquals(1, result.getStock());
        assertEquals(2, result.getUserCount());
        assertEquals(1, result.getOrderCount());
        assertEquals(0, result.getStockGap());          // 1 + 2 = 3，库存账是平的
        assertEquals(java.util.List.of(1002L), result.getMissingUserIds());
        assertTrue(result.getExtraUserIds().isEmpty());
        assertFalse(result.isOverSold());
        assertTrue(result.hasIssue(), "少卖应被标记为异常");
    }

    @Test
    void shouldBeCleanWhenAllOrdersExist() {
        insertOrder(1002L);

        ReconcileResult result = service.reconcileOne(SPU_ID);

        assertTrue(result.getMissingUserIds().isEmpty());
        assertTrue(result.getExtraUserIds().isEmpty());
        assertEquals(0, result.getStockGap());
        assertFalse(result.hasIssue(), "账目一致时不应报异常");
    }

    @Test
    void shouldDetectOverCompensatedStock() {
        insertOrder(1002L);
        redisTemplate.opsForValue().set(STOCK_KEY, "3");  // 补偿把库存还多了

        ReconcileResult result = service.reconcileOne(SPU_ID);

        assertEquals(2, result.getStockGap(), "3 + 2 - 3 = 2，应检出库存账目不平");
        assertTrue(result.hasIssue());
    }

    private void insertOrder(Long userId) {
        jdbcTemplate.update("INSERT INTO trade_order " +
                "(tenant_id, order_no, user_id, total_amount, pay_amount, state, seckill_key, deleted) " +
                "VALUES (0, ?, ?, 199.00, 199.00, '1000', ?, 0)",
                UUID.randomUUID().toString().replace("-", ""), userId, "999001_" + userId);
    }
}
