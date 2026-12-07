package com.mallpro.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 【第 12 期 · 补单专用隔离线程池（从 mall-server 整体搬来）】
 *
 * 拆进程后这个池的意义更明确了：
 * 在本进程里，池占满只会拖慢"批量补单"，绝不会影响在线下单——
 * 因为在线下单根本不在这个 JVM 里。这正是当初把它从公共 ForkJoinPool
 * 里剥出来的目的，只是拆开之后才真正兑现。
 */
@Configuration
public class SeckillOrderExecutorConfig {

    @Bean("seckillOrderExecutor")
    public Executor seckillOrderExecutor(
            @Value("${mall.seckill.compensate.pool.core-size:4}") int coreSize,
            @Value("${mall.seckill.compensate.pool.max-size:8}") int maxSize,
            @Value("${mall.seckill.compensate.pool.queue-capacity:100}") int queueCapacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(coreSize);
        executor.setMaxPoolSize(maxSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("seckill-order-creator-");
        executor.setKeepAliveSeconds(60);
        executor.setAllowCoreThreadTimeOut(true);
        // 池满直接拒绝 → 上层按"超时"路径重试，而不是静默丢任务
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }
}
