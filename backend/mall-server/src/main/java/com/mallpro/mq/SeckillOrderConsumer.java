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

/**
 * 【第6期 D3 · 抢购消息消费端】
 *
 * 容器在 SeckillMqConfig 里已经配好，这里只做两件事：
 *   ① 注册监听：以消费组身份从 Stream 拉消息
 *   ② 消费消息：把抢购消息变成 trade_order，成功才 ACK
 *
 * 【为什么不用 receiveAutoAck】
 *   autoAck 是一消费完就 ACK，哪怕建单失败也会把消息丢掉 —— 少卖。
 *   这里用手动 ACK：只有订单确认落库才 ack；失败则消息留在 Pending 列表，
 *   等下次启动或 D4 对账任务认领重试。
 *
 * 【幂等的两层】
 *   1. 业务层：先按 seckill_key 查，已存在就当消费成功（消息重复投递无副作用）
 *   2. 数据库层：seckill_key 唯一索引兜底，并发重复投递时由唯一键挡住
 */
@Slf4j
@Component
public class SeckillOrderConsumer {

    private static final int MAX_RETRY = 3;
    private static final String CONSUMER_NAME = "seckill-order-consumer-1";

    private final StringRedisTemplate redisTemplate;
    private final SeckillOrderCreationService creationService;
    private final StreamMessageListenerContainer<String, MapRecord<String, String, String>> container;
    private final SeckillMqProducer producer;

    /** 第 12 期开关：默认 true（单进程跑法不变），四进程部署时由启动脚本置 false。 */
    @Value("${mall.mq.consumer.enabled:true}")
    private boolean consumerEnabled = true;

    public SeckillOrderConsumer(StringRedisTemplate redisTemplate,
                                SeckillOrderCreationService creationService,
                                StreamMessageListenerContainer<String, MapRecord<String, String, String>> container,
                                SeckillMqProducer producer) {
        this.redisTemplate = redisTemplate;
        this.creationService = creationService;
        this.container = container;
        this.producer = producer;
    }

    @PostConstruct
    public void register() {
        // 【第 12 期】消费已搬到 mall-job-server（8091）。四进程部署时由启动脚本传
        // --mall.mq.consumer.enabled=false 关掉本地消费；默认 true 是为了保持
        // "单进程跑法"和既有集成测试（SeckillOrderConsumerTest）仍然可用。
        //
        // 注意：即使两边同时开着也不会重复建单——同一个消费组下多实例是竞争消费，
        // 一条消息只会投给其中一个。真正的风险是"重启时 Pending 记在别人名下"。
        if (!consumerEnabled) {
            log.warn("本进程不启动 Stream 消费（mall.mq.consumer.enabled=false），消费由 mall-job-server 承担");
            return;
        }

        // lastConsumed() = 从消费组上次交付的位置之后开始读（">"）
        // 练习版单实例运行，consumer 名字写死即可；多实例要用实例标识区分。
        container.receive(
                Consumer.from(producer.getConsumerGroup(), CONSUMER_NAME),
                StreamOffset.create(producer.getStreamKey(), ReadOffset.lastConsumed()),
                this::onMessage);

        // 坑：StreamMessageListenerContainer 的 isAutoStartup() 默认是 false，
        // 只注册监听器不会开始轮询，必须显式 start()。
        container.start();
        log.info("秒杀订单消费者已注册并启动：stream={}, group={}", producer.getStreamKey(), producer.getConsumerGroup());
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
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            try {
                creationService.createOrderIfAbsent(message);
                acknowledge(record.getId());
                log.info("秒杀订单已落库：orderNo={}, seckillKey={}, recordId={}",
                        message.getOrderNo(), message.getSeckillKey(), record.getId());
                return true;
            } catch (DuplicateKeyException e) {
                // 唯一键命中 = 之前已经建过单，幂等成功，照常 ACK
                log.info("消息重复投递，订单已存在：seckillKey={}", message.getSeckillKey());
                acknowledge(record.getId());
                return true;
            } catch (Exception e) {
                log.warn("消费失败（第 {}/{} 次）：recordId={}, err={}",
                        attempt, MAX_RETRY, record.getId(), e.getMessage());
                if (attempt == MAX_RETRY) {
                    // 故意不 ACK：消息留在 Pending，交给 D4 对账任务认领重试
                    log.error("消息连续 {} 次消费失败，留在 Pending 待补偿：recordId={}", MAX_RETRY, record.getId());
                }
            }
        }
        return false;
    }

    private void acknowledge(RecordId recordId) {
        redisTemplate.opsForStream().acknowledge(
                producer.getStreamKey(), producer.getConsumerGroup(), recordId);
    }
}
