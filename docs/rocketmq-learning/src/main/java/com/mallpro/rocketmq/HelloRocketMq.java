package com.mallpro.rocketmq;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 样板：一条普通消息的「生产 → 消费」最小闭环。
 *
 * 和本仓库 Redis Stream 的对照（用 Java 类比）：
 *   RocketMQ Producer   ≈ redisTemplate.opsForStream().add(streamKey, fields)
 *   RocketMQ Consumer   ≈ StreamMessageListenerContainer + @StreamListener
 *   Topic               ≈ Stream Key（如 goods:index:stream）
 *   ConsumerGroup       ≈ 消费组（如 goods-index-group）
 *   Tag                 ≈ 同一 Stream 里 fields.put("op", "UPSERT/DELETE/REBUILD") 的细分
 *   CONSUME_SUCCESS     ≈ XACK；返回 RECONSUME_LATER ≈ 不 ACK，留 Pending 重投
 *
 * 但 RocketMQ 比 Redis Stream 多了：消息持久化到磁盘（CommitLog，不是 Redis 内存）、
 * 天然支持多消费者组各自独立消费同一条消息、延迟消息、事务消息、死信队列。
 *
 * 运行前先执行：powershell -File docs/rocketmq-learning/start-broker.ps1 -Download
 */
public class HelloRocketMq {

    private static final String NAMESRV = "127.0.0.1:9876";
    private static final String TOPIC = "HelloTopic";

    public static void main(String[] args) throws Exception {
        // ---------- 1. 消费者：先启动，避免消息发出去时没人接 ----------
        // 消费组名相当于「同一个队列的多个实例共享位点」：
        // 同组多实例 = 竞争消费（负载均衡）；不同组 = 各自收到全量消息（广播语义）。
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer("hello-consumer-group");
        consumer.setNamesrvAddr(NAMESRV);
        // "*" 表示订阅该 Topic 下所有 Tag；也可写 "TagA || TagB" 做过滤
        consumer.subscribe(TOPIC, "*");
        consumer.registerMessageListener((MessageListenerConcurrently) (List<MessageExt> msgs,
                                                                       ConsumeConcurrentlyContext ctx) -> {
            for (MessageExt msg : msgs) {
                // TODO 练习 1：把这里改成「解析 JSON 并模拟写 ES / 建订单」，
                //  再故意抛一次异常，观察 RocketMQ 的重试队列（%RETRY%hello-consumer-group）如何重投。
                System.out.printf("收到消息: msgId=%s tag=%s body=%s%n",
                        msg.getMsgId(), msg.getTags(),
                        new String(msg.getBody(), StandardCharsets.UTF_8));
            }
            // 返回 CONSUME_SUCCESS 相当于 Redis Stream 的 XACK；
            // 返回 RECONSUME_LATER 则稍后重投（默认最多重试 16 次，之后进死信队列 %DLQ%...）。
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
        System.out.println("消费者已启动，等待消息...");

        // ---------- 2. 生产者：发送一条普通消息 ----------
        DefaultMQProducer producer = new DefaultMQProducer("hello-producer-group");
        producer.setNamesrvAddr(NAMESRV);
        producer.start();
        // Message(topic, tag, body)：tag 类似给消息贴的子类型标签
        Message msg = new Message(TOPIC, "TagA", "hello rocketmq".getBytes(StandardCharsets.UTF_8));
        // send() 是同步发送：等 Broker 返回 SendResult 才继续，类似「确认入队」。
        // 对比 Redis Stream：XADD 返回 RecordId，但发布失败我们只记 warn（ GoodsIndexSyncPublisher）。
        System.out.println("发送结果: " + producer.send(msg).getSendStatus());
        // TODO 练习 2：试试 sendAsync() 与 sendOneway()，比较吞吐与可靠性差异。

        // 留几秒让消费者回调完成，然后优雅关闭（真实 Spring 应用由容器管理生命周期）
        Thread.sleep(3000);
        producer.shutdown();
        consumer.shutdown();
    }
}
