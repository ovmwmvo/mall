package com.mallpro.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;

import java.time.Duration;

/**
 * 【第6期 D3 · Redis Stream 监听容器】
 *
 * StreamMessageListenerContainer 相当于 MQ 的"消费者线程池"：
 * 它内部起线程轮询 Stream，把消息分发给注册上来的 StreamListener，
 * 并负责消费组、ACK 等细节。这里先把容器配好，D3 后半段
 * 实现消费端时只需要 container.receiveAutoAck(...) 注册监听器即可。
 *
 * 注意：容器本身是 SmartLifecycle，随 Spring 启动/停止；
 * 现在还没有注册任何监听器，所以空转不会消费消息，不会抢走数据。
 */
@Slf4j
@Configuration
public class SeckillMqConfig {

    @Bean
    public StreamMessageListenerContainer<String, MapRecord<String, String, String>> seckillStreamListenerContainer(
            RedisConnectionFactory connectionFactory) {
        StreamMessageListenerContainer.StreamMessageListenerContainerOptions<String, MapRecord<String, String, String>> options =
                StreamMessageListenerContainer.StreamMessageListenerContainerOptions.builder()
                        .pollTimeout(Duration.ofMillis(500))   // 阻塞读超时：500ms 拉一次，兼顾实时性和空转开销
                        .batchSize(10)                          // 一次最多取 10 条，避免单批太大拖慢处理
                        .errorHandler(t -> log.error("秒杀消息监听异常", t)) // 不让监听器里的异常被容器吞掉
                        .build();
        return StreamMessageListenerContainer.create(connectionFactory, options);
    }
}
