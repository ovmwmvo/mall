package com.mallpro.mq;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.TradeOrderMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 【第 12 期 · 任务进程消费端集成测试】
 *
 * 与 mall-server 里那份 SeckillOrderConsumerTest 验证的是同一件事
 * （发消息 → 异步建单 → 重复投递不多建），但跑在**任务进程自己的上下文**里。
 *
 * 为什么拆开后要再写一遍：
 * 消费者搬了家，原来那份测试只能证明"mall-server 里的消费者能用"——
 * 而四进程部署时 mall-server 的消费者是关着的。搬家后的代码如果没有
 * 自己的测试，就等于"改了但没验"。这类"搬家类重构"的回归最容易被漏掉。
 *
 * 这里不再用 producer.send，而是直接 XADD：
 * 任务进程没有生产者，测试要模拟的是"上游（在线服务）投了一条消息"，
 * 从 Redis 侧直接写入比借一个本不该存在的 Bean 更贴近真实边界。
 */
@SpringBootTest
class JobServerConsumerTest {

    @Autowired
    private SeckillStreamRegistry streamRegistry;

    @Autowired
    private TradeOrderMapper orderMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void shouldCreateOrderAndBeIdempotent() throws InterruptedException, java.sql.SQLException, java.io.IOException {
        String seckillKey = "test_job_" + System.currentTimeMillis();
        SeckillOrderMessage message = SeckillOrderMessage.of(
                1L, 999998L, 1L, seckillKey, new BigDecimal("199.00"));
        List<RecordId> sentIds = new ArrayList<>();

        try {
            sentIds.add(redisTemplate.opsForStream().add(streamRegistry.getStreamKey(), message.toMap()));
            TradeOrder order = awaitOrder(seckillKey);
            assertNotNull(order, "任务进程的消费端应在若干秒内建出订单");
            assertEquals(message.getOrderNo(), order.getOrderNo());
            assertEquals("1000", order.getState());
            assertEquals(0, new BigDecimal("199.00").compareTo(order.getTotalAmount()));
            assertEquals(999998L, order.getUserId());

            // 同一条消息再投一次：seckillKey 相同，不应多出一单
            sentIds.add(redisTemplate.opsForStream().add(streamRegistry.getStreamKey(), message.toMap()));
            Thread.sleep(1200);
            Long count = orderMapper.selectCount(
                    new LambdaQueryWrapper<TradeOrder>().eq(TradeOrder::getSeckillKey, seckillKey));
            assertEquals(1L, count, "重复投递不能产生第二笔订单");
        } finally {
            // mall_job 是最小权限账号（trade_order 仅 SELECT/INSERT），不能为测试放宽生产权限；
            // 清理测试单改用业务账号 mall_server（该账号 M3 要求 SSL，故 useSSL=true），
            // 口令从项目根 .env.local 读取（避免环境变量传递差异）
            java.util.Properties envProps = new java.util.Properties();
            try (java.io.Reader r = java.nio.file.Files.newBufferedReader(
                    java.nio.file.Path.of("../../.env.local"), java.nio.charset.StandardCharsets.UTF_8)) {
                envProps.load(r);
            }
            String cleanupPwd = envProps.getProperty("MALL_DB_PASSWORD_SERVER");
            if (cleanupPwd != null && !cleanupPwd.isBlank()) {
                try (java.sql.Connection conn = java.sql.DriverManager.getConnection(
                        "jdbc:mysql://127.0.0.1:3306/mall_pro_learn?useSSL=true&allowPublicKeyRetrieval=true",
                        "mall_server", cleanupPwd);
                     java.sql.PreparedStatement ps = conn.prepareStatement(
                             "DELETE FROM trade_order WHERE seckill_key = ?")) {
                    ps.setString(1, seckillKey);
                    ps.executeUpdate();
                }
            }
            if (!sentIds.isEmpty()) {
                redisTemplate.opsForStream().delete(streamRegistry.getStreamKey(),
                        sentIds.toArray(new RecordId[0]));
            }
        }
    }

    /** 组与流都要在案：这是任务进程启动时必须完成的两件基础设施工作。 */
    @Test
    void shouldHaveStreamAndConsumerGroup() {
        assertTrue(Boolean.TRUE.equals(redisTemplate.hasKey(streamRegistry.getStreamKey())),
                "任务进程启动时应当已创建 Stream（XGROUP CREATE ... MKSTREAM）");
        assertNotNull(redisTemplate.opsForStream()
                .groups(streamRegistry.getStreamKey()), "消费组必须存在");
    }

    private TradeOrder awaitOrder(String seckillKey) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            TradeOrder order = orderMapper.selectOne(
                    new LambdaQueryWrapper<TradeOrder>().eq(TradeOrder::getSeckillKey, seckillKey));
            if (order != null) {
                return order;
            }
            Thread.sleep(100);
        }
        return null;
    }
}
