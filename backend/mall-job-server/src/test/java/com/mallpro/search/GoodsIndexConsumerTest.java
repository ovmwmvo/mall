package com.mallpro.search;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 【ES 索引同步单测】纯 Mockito，不依赖 Redis/ES。
 * 验证三类事件路由与「成功 ACK / 失败留 Pending」语义。
 */
@ExtendWith(MockitoExtension.class)
class GoodsIndexConsumerTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private StreamMessageListenerContainer<String, MapRecord<String, String, String>> container;
    @Mock private GoodsIndexService indexService;
    @Mock private StreamOperations<String, Object, Object> streamOps;

    @BeforeEach
    void stubStreamOps() {
        lenient().when(redisTemplate.opsForStream()).thenReturn(streamOps);
    }

    private GoodsIndexConsumer consumer() {
        return new GoodsIndexConsumer(redisTemplate, container, indexService,
                "goods:index:stream", "goods-index-group", false);
    }

    @Test
    void upsertRoutesToIndexServiceAndAcks() throws Exception {
        GoodsIndexConsumer c = consumer();
        MapRecord<String, String, String> record = record(Map.of(
                "op", "UPSERT", "id", "3", "name", "耳机", "price", "300.00", "status", "1"));
        assertTrue(c.onMessageWithResult(record));
        verify(indexService).upsert(argThat(f -> "3".equals(f.get("id")) && "耳机".equals(f.get("name"))));
        verify(streamOps).acknowledge(eq("goods:index:stream"), eq("goods-index-group"), any(RecordId[].class));
    }

    @Test
    void deleteRoutesAndRebuildRoutes() throws Exception {
        GoodsIndexConsumer c = consumer();
        assertTrue(c.onMessageWithResult(record(Map.of("op", "DELETE", "id", "3"))));
        verify(indexService).deleteById(3L);
        assertTrue(c.onMessageWithResult(record(Map.of("op", "REBUILD"))));
        verify(indexService).rebuildFromMysql();
    }

    @Test
    void failureDoesNotAckSoMessageStaysPending() throws Exception {
        doThrow(new RuntimeException("es down")).when(indexService).upsert(anyMap());
        GoodsIndexConsumer c = consumer();
        assertFalse(c.onMessageWithResult(record(Map.of("op", "UPSERT", "id", "3"))));
        verify(streamOps, never()).acknowledge(anyString(), anyString(), any(RecordId[].class));
    }

    private static MapRecord<String, String, String> record(Map<String, String> fields) {
        return MapRecord.create("goods:index:stream", fields);
    }
}
