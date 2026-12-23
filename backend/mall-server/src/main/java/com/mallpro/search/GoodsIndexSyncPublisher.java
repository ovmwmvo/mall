package com.mallpro.search;

import com.mallpro.entity.GoodsSpu;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 【ES 索引同步 · 事件发布器】
 *
 * 商品写路径只写 MySQL，然后往独立 Stream 发一条同步事件；
 * mall-job-server 消费该事件并写入 ES 索引。这样：
 *   1. ES 故障不会拖垮商品写入（Stream 里积压，ES 恢复后自动追平）；
 *   2. 与秒杀订单流 seckill:order:stream 完全隔离，互不影响；
 *   3. 事件带商品快照，消费端无需反查 MySQL，天然幂等（按 id 覆盖写）。
 *
 * 发布失败只记 warn 不抛异常：索引同步是异步增强，不能让主流程失败。
 */
@Slf4j
@Service
public class GoodsIndexSyncPublisher {

    public static final String OP_UPSERT = "UPSERT";
    public static final String OP_DELETE = "DELETE";
    public static final String OP_REBUILD = "REBUILD";

    private final StringRedisTemplate redisTemplate;
    private final String streamKey;

    public GoodsIndexSyncPublisher(StringRedisTemplate redisTemplate,
                                   @Value("${mall.search.es.stream-key:goods:index:stream}") String streamKey) {
        this.redisTemplate = redisTemplate;
        this.streamKey = streamKey;
    }

    /** 发布商品新增/更新事件（携带完整快照） */
    public RecordId publishUpsert(GoodsSpu spu) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("op", OP_UPSERT);
        fields.put("id", String.valueOf(spu.getId()));
        fields.put("tenantId", str(spu.getTenantId()));
        fields.put("categoryId", str(spu.getCategoryId()));
        fields.put("name", str(spu.getName()));
        fields.put("subtitle", str(spu.getSubtitle()));
        fields.put("mainImage", str(spu.getMainImage()));
        fields.put("price", str(spu.getPrice()));
        fields.put("stock", str(spu.getStock()));
        fields.put("status", str(spu.getStatus()));
        fields.put("updatedAt", spu.getUpdatedAt() == null ? "" : String.valueOf(spu.getUpdatedAt().getTime()));
        return publish(fields);
    }

    /** 发布商品删除/下架事件 */
    public RecordId publishDelete(Long id) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("op", OP_DELETE);
        fields.put("id", String.valueOf(id));
        return publish(fields);
    }

    /** 发布全量重建事件，消费端会从 MySQL 重新灌入全部上架商品 */
    public RecordId publishRebuild() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("op", OP_REBUILD);
        return publish(fields);
    }

    private RecordId publish(Map<String, String> fields) {
        try {
            RecordId id = redisTemplate.opsForStream().add(streamKey, fields);
            log.info("[ES同步] 已发布事件：op={}, id={}, recordId={}", fields.get("op"), fields.get("id"), id);
            return id;
        } catch (Exception e) {
            log.warn("[ES同步] 发布事件失败（不影响主流程）：op={}, err={}", fields.get("op"), e.getMessage());
            return null;
        }
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }
}
