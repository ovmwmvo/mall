package com.mallpro.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;

import java.time.Duration;

/**
 * 【第 12 期 · Stream 监听容器（从 mall-server 整体搬来）】
 *
 * 和 mall-server 里的同名类一字不差，因为容器本身就是"线程池 + 轮询"，
 * 与业务无关。它必须跟着消费者一起搬——容器和监听器分居两个进程的话，
 * 监听器永远不会被回调。
 *
 * 搬运时没有改任何参数，这是有意的：
 *   拆进程要改的是"谁在跑"，不是"怎么跑"。参数一改，出问题时
 *   就分不清是拆进程引入的，还是调参引入的。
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
