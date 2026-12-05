package com.mallpro.mq;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamInfo;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【第6期 D3 · 基础设施验收测试】
 *
 * 验证三件事：
 *   1. 应用启动时消费组被自动创建（XGROUP CREATE 生效）
 *   2. 生产者能 XADD 一条消息，并且能从 Stream 读回来
 *   3. 消息载荷 序列化 -> 反序列化 不丢字段
 *
 * 注意：消费端上线后，这条测试消息也会被消费并建单，
 * 所以 seckillKey 用独立前缀，并在 finally 里物理清理订单，避免污染压测数据。
 */
@SpringBootTest
class SeckillMqProducerTest {

    @Autowired
    private SeckillMqProducer producer;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void sendAndReadBack() throws InterruptedException {
        StreamOperations<String, String, String> ops = redisTemplate.opsForStream();

        // ① 消费组在 @PostConstruct 阶段已创建
        StreamInfo.XInfoGroups groups = ops.groups(producer.getStreamKey());
        assertTrue(groups.stream().anyMatch(g -> producer.getConsumerGroup().equals(g.groupName())),
                "消费组应随应用启动自动创建");

        // ② 消息载荷往返转换
        // 用独立 seckillKey：消费端上线后这条消息也会触发建单，不能占用真实幂等键
        String seckillKey = "probe_" + System.currentTimeMillis();
        SeckillOrderMessage message = SeckillOrderMessage.of(1L, 42L, 0L, seckillKey, new BigDecimal("199.00"));
        SeckillOrderMessage restored = SeckillOrderMessage.fromMap(message.toMap());
        assertEquals(message.getOrderNo(), restored.getOrderNo());
        assertEquals(message.getSeckillKey(), restored.getSeckillKey());
        assertEquals(0, new BigDecimal("199.00").compareTo(restored.getTotalAmount()));

        // ③ 发送 -> 读回
        RecordId id = producer.send(message);
        assertNotNull(id, "XADD 应返回消息 id");
        try {
            List<MapRecord<String, String, String>> records =
                    ops.range(producer.getStreamKey(), Range.closed("-", "+"));
            assertTrue(records.stream()
                            .anyMatch(r -> message.getOrderNo().equals(r.getValue().get(SeckillOrderMessage.FIELD_ORDER_NO))),
                    "Stream 中应能读到刚发出去的消息");
        } finally {
            // 等消费端可能创建的订单落库后清理，避免污染后续压测数据
            Thread.sleep(1200);
            jdbcTemplate.update("DELETE FROM trade_order WHERE seckill_key = ?", seckillKey);
            ops.delete(producer.getStreamKey(), id);
        }
    }
}
