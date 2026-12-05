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

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【第6期 D3 · 消费端集成测试】
 *
 * 真发一条消息到 Redis Stream，等消费端异步建单，再核对订单字段；
 * 随后重复投递同一条消息，验证幂等不会建出第二单。
 *
 * 注意：测试用独立的 seckillKey（test_时间戳），结束物理删除，
 * 不影响正式秒杀数据和压测统计。
 */
@SpringBootTest
class SeckillOrderConsumerTest {

    @Autowired
    private SeckillMqProducer producer;

    @Autowired
    private TradeOrderMapper orderMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void shouldCreateOrderAndBeIdempotent() throws InterruptedException {
        String seckillKey = "test_" + System.currentTimeMillis();
        SeckillOrderMessage message = SeckillOrderMessage.of(
                1L, 999999L, 1L, seckillKey, new BigDecimal("199.00"));
        List<RecordId> sentIds = new ArrayList<>();

        try {
            sentIds.add(producer.send(message));
            TradeOrder order = awaitOrder(seckillKey);
            assertNotNull(order, "消费端应在若干秒内建出订单");
            assertEquals(message.getOrderNo(), order.getOrderNo());
            assertEquals("1000", order.getState());
            assertEquals(0, new BigDecimal("199.00").compareTo(order.getTotalAmount()));
            assertEquals(999999L, order.getUserId());

            // 同一条消息再投一次：seckillKey 相同，不应多出一单
            sentIds.add(producer.send(message));
            Thread.sleep(1200);
            Long count = orderMapper.selectCount(
                    new LambdaQueryWrapper<TradeOrder>().eq(TradeOrder::getSeckillKey, seckillKey));
            assertEquals(1L, count, "重复投递不能产生第二笔订单");
        } finally {
            jdbcTemplate.update("DELETE FROM trade_order WHERE seckill_key = ?", seckillKey);
            // ACK 不会删除 Stream 条目，测试条目按 id 精确清掉，避免长期堆积
            if (!sentIds.isEmpty()) {
                redisTemplate.opsForStream().delete(producer.getStreamKey(),
                        sentIds.toArray(new RecordId[0]));
            }
        }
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
