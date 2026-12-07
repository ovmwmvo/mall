package com.mallpro.mq;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 【第 12 期 · Stream 名字与消费组登记】
 *
 * 对应 mall-server 里的 SeckillMqProducer —— 但故意换了个名字、砍掉了 send()。
 *
 * 为什么不再叫 Producer：
 * 本进程一条消息都不生产。留着 send() 会让人误以为"任务进程也能投消息"，
 * 而实际上抢购消息的唯一生产者是在线请求（SeckillService 里的 Lua 脚本）。
 * 能力缺失本身就是文档：没有 send，就没有第二个人能伪造抢购消息。
 *
 * 剩下的职责只有两件：
 *   ① 把 streamKey / consumerGroup 这两个名字集中一处（对账、补偿、消费者都要用）
 *   ② 启动时确保消费组存在（XGROUP CREATE ... MKSTREAM）
 *
 * ②必须留在本进程：假如 mall-server 没启动、或它把本地消费关掉了（第 12 期就是这样），
 * 消费组就没人建。消费者对着一个不存在的组 receive() 会直接抛错，
 * 而错误发生在启动阶段，排查成本最低——这是"谁消费谁建组"的正当理由。
 *
 * 两个 key 与 mall-server 的 yml 必须完全一致：
 * 它们是跨进程的契约，改任何一边都要同时改另一边。真实项目里这类常量
 * 通常放进共享契约模块（mall-api），这里因为只在任务进程内部使用，
 * 用配置项 + 同名 key 表达即可。
 */
@Slf4j
@Component
public class SeckillStreamRegistry {

    private final StringRedisTemplate redisTemplate;
    private final String streamKey;
    private final String consumerGroup;

    public SeckillStreamRegistry(StringRedisTemplate redisTemplate,
                                 @Value("${mall.seckill.mq.stream-key:seckill:order:stream}") String streamKey,
                                 @Value("${mall.seckill.mq.consumer-group:seckill-order-group}") String consumerGroup) {
        this.redisTemplate = redisTemplate;
        this.streamKey = streamKey;
        this.consumerGroup = consumerGroup;
    }

    @PostConstruct
    public void initConsumerGroup() {
        try {
            redisTemplate.opsForStream().createGroup(streamKey, consumerGroup);
            log.info("消费组已创建：stream={}, group={}", streamKey, consumerGroup);
        } catch (RedisSystemException e) {
            // 组已存在 → BUSYGROUP，正常；其它异常（连不上 Redis / 没权限）必须冒出来
            Throwable root = e;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            if (root.getMessage() == null || !root.getMessage().contains("BUSYGROUP")) {
                throw e;
            }
            log.info("消费组已存在，跳过创建：stream={}, group={}", streamKey, consumerGroup);
        }
    }

    public String getStreamKey() {
        return streamKey;
    }

    public String getConsumerGroup() {
        return consumerGroup;
    }
}
