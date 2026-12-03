package com.mallpro.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 【第6期 D4 · 补单专用隔离线程池】
 *
 * 为什么不能再用 ForkJoinPool.commonPool：
 *   CompletableFuture.supplyAsync(...) 不传 executor 时用的是 JVM 公共池，
 *   Spring 的并行流、其他异步任务也用它。补偿时一批 SQL 卡住会把公共池占满，
 *   连无关功能都跟着变慢——这就是典型的"没有隔离"。
 *
 * 这里给补单单独开一个池：
 *   - 线程数有上限，最坏情况只拖慢补单，不影响 Web 请求
 *   - 队列有界，差异再多也不会无限堆积内存
 *   - AbortPolicy：池满直接拒绝，抛异常让补偿端按"超时重试"路径处理，
 *     而不是悄悄丢任务（CallerRunsPolicy 会让定时任务线程自己跑 SQL，又卡住了）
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
        // 关掉后allowCoreThreadTimeOut 让空闲线程回收，长期不补偿时不占资源
        executor.setKeepAliveSeconds(60);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }
}
