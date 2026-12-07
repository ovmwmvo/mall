package com.mallpro.mq;

import com.mallpro.service.SeckillOrderCreationService;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 【第 12 期 · 抢购消息消费端（从 mall-server 整体搬来）】
 *
 * 逻辑一字未改，只多了三样东西：
 *   ① 消费计数成功/失败 —— /job/health 要用它回答"你到底在干活吗"
 *   ② consumerName 可配置 —— 见下面"多实例"那段
 *   ③ 依赖从 SeckillMqProducer 换成 SeckillStreamRegistry（本进程没有生产者）
 *
 * 【为什么搬走而不是两边都跑】
 * 同一个消费组下多实例是"竞争消费"：一条消息只会投给其中一个消费者，
 * 所以两个进程同时开着**不会重复建单**。但它带来两个麻烦：
 *   - 业务发版重启时，正在处理的那几条消息会变成长时间 Pending，
 *     而认领逻辑在另一个进程里，得等它下一轮（默认 120s）才捞回来；
 *   - 消费失败的原因（建单 SQL 超时 / 唯一键冲突）和在线请求的日志
 *     混在同一个文件里，排查时得先分辨"这条日志谁打的"。
 * 搬走之后，消费吞吐只取决于任务进程的资源，与在线流量彻底解耦。
 *
 * 【多实例：consumerName 必须唯一】
 * Pending 列表是按"消费者名字"记账的。两个实例用同一个名字，
 * 重启后新实例会继承旧实例名下的 Pending，看起来像"消息被吞了"——
 * 实际上它们被记在别人名下，自家 pending 查询永远看不到。
 * 所以这里默认取主机名+端口，部署多个副本时不用改配置也不会撞名。
 */
@Slf4j
@Component
public class SeckillOrderConsumer {

    private static final int MAX_RETRY = 3;

    private final StringRedisTemplate redisTemplate;
    private final SeckillOrderCreationService creationService;
    private final StreamMessageListenerContainer<String, MapRecord<String, String, String>> container;
    private final SeckillStreamRegistry streamRegistry;
    private final String consumerName;

    /** 健康端点用的计数：成功 ACK 的条数 / 连续失败后留在 Pending 的条数。 */
    private final AtomicLong ackedCount = new AtomicLong();
    private final AtomicLong failedCount = new AtomicLong();
    private final AtomicLong lastMessageAt = new AtomicLong();

    public SeckillOrderConsumer(StringRedisTemplate redisTemplate,
                                SeckillOrderCreationService creationService,
                                StreamMessageListenerContainer<String, MapRecord<String, String, String>> container,
                                SeckillStreamRegistry streamRegistry,
                                @Value("${mall.mq.consumer-name:}") String consumerName) {
        this.redisTemplate = redisTemplate;
        this.creationService = creationService;
        this.container = container;
        this.streamRegistry = streamRegistry;
        this.consumerName = (consumerName == null || consumerName.isBlank())
                ? defaultConsumerName()
                : consumerName;
    }

    @PostConstruct
    public void register() {
        // lastConsumed() = 从消费组上次交付的位置之后开始读（">"）
        container.receive(
                Consumer.from(streamRegistry.getConsumerGroup(), consumerName),
                StreamOffset.create(streamRegistry.getStreamKey(), ReadOffset.lastConsumed()),
                this::onMessage);

        // 坑：StreamMessageListenerContainer 的 isAutoStartup() 默认是 false，
        // 只注册监听器不会开始轮询，必须显式 start()。
        container.start();
        log.info("秒杀订单消费者已注册并启动：stream={}, group={}, consumer={}",
                streamRegistry.getStreamKey(), streamRegistry.getConsumerGroup(), consumerName);
    }

    /** 容器轮询到消息时回调（StreamListener 要求 void，返回值会被丢弃）。 */
    public void onMessage(MapRecord<String, String, String> record) {
        onMessageWithResult(record);
    }

    /**
     * 和 onMessage 同样的逻辑，但返回是否成功 ACK——
     * 补偿端认领重放时要用这个结果给熔断器记成功/失败。
     *
     * @return true = 订单落库（或幂等命中）并 ACK；false = 失败，消息留在 Pending
     */
    public boolean onMessageWithResult(MapRecord<String, String, String> record) {
        SeckillOrderMessage message = SeckillOrderMessage.fromMap(record.getValue());
        lastMessageAt.set(System.currentTimeMillis());
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            try {
                creationService.createOrderIfAbsent(message);
                acknowledge(record.getId());
                ackedCount.incrementAndGet();
                log.info("秒杀订单已落库：orderNo={}, seckillKey={}, recordId={}",
                        message.getOrderNo(), message.getSeckillKey(), record.getId());
                return true;
            } catch (DuplicateKeyException e) {
                // 唯一键命中 = 之前已经建过单，幂等成功，照常 ACK
                log.info("消息重复投递，订单已存在：seckillKey={}", message.getSeckillKey());
                acknowledge(record.getId());
                ackedCount.incrementAndGet();
                return true;
            } catch (Exception e) {
                log.warn("消费失败（第 {}/{} 次）：recordId={}, err={}",
                        attempt, MAX_RETRY, record.getId(), e.getMessage());
                if (attempt == MAX_RETRY) {
                    // 故意不 ACK：消息留在 Pending，交给补偿任务认领重试
                    failedCount.incrementAndGet();
                    log.error("消息连续 {} 次消费失败，留在 Pending 待补偿：recordId={}", MAX_RETRY, record.getId());
                }
            }
        }
        return false;
    }

    private void acknowledge(RecordId recordId) {
        redisTemplate.opsForStream().acknowledge(
                streamRegistry.getStreamKey(), streamRegistry.getConsumerGroup(), recordId);
    }

    /** 主机名 + pid：同一台机器多副本也不会撞名。 */
    private String defaultConsumerName() {
        String host;
        try {
            host = java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            host = "unknown-host";
        }
        return "seckill-order-consumer-" + host + "-" + ProcessHandle.current().pid();
    }

    public String getConsumerName() {
        return consumerName;
    }

    public long getAckedCount() {
        return ackedCount.get();
    }

    public long getFailedCount() {
        return failedCount.get();
    }

    public long getLastMessageAt() {
        return lastMessageAt.get();
    }
}
