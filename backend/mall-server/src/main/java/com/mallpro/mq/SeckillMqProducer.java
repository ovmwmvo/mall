package com.mallpro.mq;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * 【第6期 D3 · 抢购消息生产者】
 *
 * 职责只有两件事：
 *   ① 应用启动时确保消费组存在（XGROUP CREATE ... MKSTREAM）
 *   ② 把抢购成功的消息写入 Redis Stream（XADD），返回消息 id
 *
 * 【为什么选 Redis Stream 而不是 RabbitMQ / RocketMQ】
 *   练习版已经引入了 spring-boot-starter-data-redis，Stream 自带消费组、
 *   ACK、Pending 列表和重试，足够演示 MQ 异步落库的核心机制，
 *   不需要额外安装中间件——环境依赖越少，越容易把注意力放在设计上。
 *
 * 【为什么消费组在生产者这边初始化】
 *   消费组是 Stream 的"基础设施"，谁先启动谁建。放在生产者里，
 *   消费者（D3 后半段实现）只需要注册监听，不用再关心建组。
 *   重启时 group 已存在会报 BUSYGROUP，属于正常情况，捕获后忽略。
 */
@Service
public class SeckillMqProducer {

    private final StringRedisTemplate redisTemplate;
    private final String streamKey;
    private final String consumerGroup;

    public SeckillMqProducer(StringRedisTemplate redisTemplate,
                             @Value("${mall.seckill.mq.stream-key}") String streamKey,
                             @Value("${mall.seckill.mq.consumer-group}") String consumerGroup) {
        this.redisTemplate = redisTemplate;
        this.streamKey = streamKey;
        this.consumerGroup = consumerGroup;
    }

    @PostConstruct
    public void initConsumerGroup() {
        try {
            // createGroup 内部会带 MKSTREAM：Stream 不存在时自动创建，
            // 偏移量用 latest()，表示只消费"建组之后"的新消息。
            redisTemplate.opsForStream().createGroup(streamKey, consumerGroup);
        } catch (RedisSystemException e) {
            // 应用重启时组已经存在 → Redis 返回 BUSYGROUP，忽略即可。
            // 其它异常（连不上 Redis、权限不足）必须抛出来，别把问题藏起来。
            Throwable root = e;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            if (root.getMessage() == null || !root.getMessage().contains("BUSYGROUP")) {
                throw e;
            }
        }
    }

    /**
     * 投递一条抢购消息，返回 Stream 分配的 RecordId（形如 "1700000000000-0"）。
     * RecordId 可以打进日志，出问题时用它定位消息。
     */
    public RecordId send(SeckillOrderMessage message) {
        return redisTemplate.opsForStream().add(streamKey, message.toMap());
    }

    public String getStreamKey() {
        return streamKey;
    }

    public String getConsumerGroup() {
        return consumerGroup;
    }
}
