package com.mallpro.search;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 【ES 索引同步 · Stream 消费端（job-server）】
 *
 * 与秒杀订单流共用同一个 StreamMessageListenerContainer，但用独立的
 * streamKey / consumerGroup，互不抢消息。
 *
 * 事件类型：
 *   - UPSERT ：按 id 覆盖写 ES（带完整商品快照，幂等）
 *   - DELETE ：按 id 删除 ES 文档
 *   - REBUILD：从 MySQL 全量重建索引（幂等，用于运维校平）
 *
 * 消费失败故意不 ACK，消息留在 Pending 待下次启动或人工重试；
 * 启动时异步从 MySQL 全量对齐一次，保证初始索引与数据库一致。
 */
@Slf4j
@Component
public class GoodsIndexConsumer implements ApplicationRunner {

    // 与 mall-server 的 GoodsIndexSyncPublisher 常量逐字一致（两进程不共享业务代码）
    public static final String OP_UPSERT = "UPSERT";
    public static final String OP_DELETE = "DELETE";
    public static final String OP_REBUILD = "REBUILD";

    private final StringRedisTemplate redisTemplate;
    private final StreamMessageListenerContainer<String, MapRecord<String, String, String>> container;
    private final GoodsIndexService indexService;
    private final String streamKey;
    private final String consumerGroup;
    private final String consumerName;
    private final boolean bootstrap;

    public GoodsIndexConsumer(StringRedisTemplate redisTemplate,
                              StreamMessageListenerContainer<String, MapRecord<String, String, String>> container,
                              GoodsIndexService indexService,
                              @Value("${mall.search.es.stream-key:goods:index:stream}") String streamKey,
                              @Value("${mall.search.es.consumer-group:goods-index-group}") String consumerGroup,
                              @Value("${mall.search.es.bootstrap:true}") boolean bootstrap) {
        this.redisTemplate = redisTemplate;
        this.container = container;
        this.indexService = indexService;
        this.streamKey = streamKey;
        this.consumerGroup = consumerGroup;
        this.bootstrap = bootstrap;
        this.consumerName = "goods-index-consumer-" + defaultHost() + "-" + ProcessHandle.current().pid();
    }

    @PostConstruct
    public void register() {
        try {
            redisTemplate.opsForStream().createGroup(streamKey, consumerGroup);
        } catch (RedisSystemException e) {
            Throwable root = e;
            while (root.getCause() != null) root = root.getCause();
            if (root.getMessage() == null || !root.getMessage().contains("BUSYGROUP")) {
                throw e;
            }
        }
        container.receive(
                Consumer.from(consumerGroup, consumerName),
                StreamOffset.create(streamKey, ReadOffset.lastConsumed()),
                this::onMessage);
        container.start();
        log.info("[ES同步] 消费者已启动：stream={}, group={}, consumer={}", streamKey, consumerGroup, consumerName);
    }

    /** 供容器回调；返回 void，异常由 onMessageWithResult 捕获后不 ACK。 */
    public void onMessage(MapRecord<String, String, String> record) {
        onMessageWithResult(record);
    }

    public boolean onMessageWithResult(MapRecord<String, String, String> record) {
        Map<String, String> fields = record.getValue();
        String op = fields.get("op");
        try {
            if (OP_UPSERT.equals(op)) {
                indexService.upsert(fields);
            } else if (OP_DELETE.equals(op)) {
                indexService.deleteById(Long.valueOf(fields.get("id")));
            } else if (OP_REBUILD.equals(op)) {
                indexService.rebuildFromMysql();
            } else {
                log.warn("[ES同步] 未知事件类型，跳过：op={}, recordId={}", op, record.getId());
            }
            acknowledge(record.getId());
            return true;
        } catch (Exception e) {
            log.error("[ES同步] 处理事件失败，留在 Pending：op={}, recordId={}, err={}",
                    op, record.getId(), e.getMessage());
            return false;
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!bootstrap) {
            return;
        }
        // 异步执行，不让 ES 首次启动耗时拖慢 job-server 就绪
        CompletableFuture.runAsync(() -> {
            try {
                indexService.rebuildFromMysql();
            } catch (Exception e) {
                log.warn("[ES同步] 启动全量对齐失败（ES 可能未启动，不影响主流程）：{}", e.getMessage());
            }
        });
    }

    private void acknowledge(RecordId recordId) {
        redisTemplate.opsForStream().acknowledge(streamKey, consumerGroup, recordId);
    }

    private static String defaultHost() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "unknown-host";
        }
    }
}
