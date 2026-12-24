package com.mallpro.search;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.mapper.GoodsSpuMapper;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.mapping.Property;
import co.elastic.clients.elasticsearch.core.DeleteRequest;
import co.elastic.clients.elasticsearch.core.IndexRequest;
import co.elastic.clients.elasticsearch.indices.CreateIndexRequest;
import co.elastic.clients.elasticsearch.indices.DeleteIndexRequest;
import co.elastic.clients.elasticsearch.indices.ExistsRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 【ES 索引服务 · 由 Stream 事件驱动】
 *
 * 索引名默认 mall_goods_spu，name/subtitle 用 IK 分词（2026-12-24）：
 *   索引期与查询期均 ik_max_word（细粒度），避免 ik_smart 把「无线耳机」合成整词
 *   而索引文本只切出「无线/耳机」导致漏召回；支持中文词组检索与相关性打分；
 *   搭配 GoodsSearchService 的 multi_match(name^3, subtitle) 使用。
 *   ⚠️ mapping 变更需删旧索引重建：调 goods:syncIndex（rebuildFromMysql）或启动时自动对齐。
 */
@Slf4j
@Service
public class GoodsIndexService {

    private final ElasticsearchClient client;
    private final GoodsSpuMapper goodsMapper;
    private final String index;

    public GoodsIndexService(ElasticsearchClient client, GoodsSpuMapper goodsMapper,
                             @Value("${mall.search.es.index:mall_goods_spu}") String index) {
        this.client = client;
        this.goodsMapper = goodsMapper;
        this.index = index;
    }

    /** 索引不存在时创建（幂等） */
    public void ensureIndex() throws Exception {
        if (client.indices().exists(ExistsRequest.of(r -> r.index(index))).value()) {
            return;
        }
        client.indices().create(CreateIndexRequest.of(r -> r.index(index).mappings(m -> m.properties(Map.of(
                "id", Property.of(p -> p.long_(l -> l)),
                "tenantId", Property.of(p -> p.long_(l -> l)),
                "categoryId", Property.of(p -> p.long_(l -> l)),
                "name", Property.of(p -> p.text(t -> t
                        .analyzer("ik_max_word").searchAnalyzer("ik_max_word"))),
                "subtitle", Property.of(p -> p.text(t -> t
                        .analyzer("ik_max_word").searchAnalyzer("ik_max_word"))),
                "mainImage", Property.of(p -> p.keyword(k -> k)),
                "price", Property.of(p -> p.scaledFloat(s -> s.scalingFactor(100.0))),
                "stock", Property.of(p -> p.integer(i -> i)),
                "status", Property.of(p -> p.integer(i -> i)),
                "updatedAt", Property.of(p -> p.long_(l -> l))
        )))));
        log.info("[ES同步] 索引已创建：{}", index);
    }

    /** 按商品快照覆盖写（id 作文档 ID，天然幂等） */
    public void upsert(Map<String, String> fields) throws Exception {
        ensureIndex();
        Long id = Long.valueOf(fields.get("id"));
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("id", id);
        putLong(doc, "tenantId", fields.get("tenantId"));
        putLong(doc, "categoryId", fields.get("categoryId"));
        doc.put("name", fields.getOrDefault("name", ""));
        doc.put("subtitle", fields.getOrDefault("subtitle", ""));
        doc.put("mainImage", fields.getOrDefault("mainImage", ""));
        if (fields.get("price") != null && !fields.get("price").isBlank()) {
            doc.put("price", Double.parseDouble(fields.get("price")));
        }
        putInt(doc, "stock", fields.get("stock"));
        putInt(doc, "status", fields.get("status"));
        putLong(doc, "updatedAt", fields.get("updatedAt"));
        client.index(IndexRequest.of(r -> r.index(index).id(String.valueOf(id)).document(doc)));
        log.info("[ES同步] 已写入文档：index={}, id={}, name={}", index, id, doc.get("name"));
    }

    /** 删除文档（404 视为成功） */
    public void deleteById(Long id) throws Exception {
        if (!client.indices().exists(ExistsRequest.of(r -> r.index(index))).value()) {
            return;
        }
        try {
            client.delete(DeleteRequest.of(r -> r.index(index).id(String.valueOf(id))));
            log.info("[ES同步] 已删除文档：index={}, id={}", index, id);
        } catch (co.elastic.clients.elasticsearch._types.ElasticsearchException e) {
            if (e.status() != 404) {
                throw e;
            }
        }
    }

    /** 全量重建：删旧索引 → 新建 → 从 MySQL 灌入全部未删除商品 */
    public int rebuildFromMysql() throws Exception {
        List<GoodsSpu> rows = goodsMapper.selectList(
                new LambdaQueryWrapper<GoodsSpu>().eq(GoodsSpu::getDeleted, 0));
        if (client.indices().exists(ExistsRequest.of(r -> r.index(index))).value()) {
            client.indices().delete(DeleteIndexRequest.of(r -> r.index(index)));
        }
        ensureIndex();
        for (GoodsSpu spu : rows) {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("id", spu.getId());
            doc.put("tenantId", spu.getTenantId());
            doc.put("categoryId", spu.getCategoryId());
            doc.put("name", spu.getName());
            doc.put("subtitle", spu.getSubtitle());
            doc.put("mainImage", spu.getMainImage());
            doc.put("price", spu.getPrice() == null ? 0.0 : spu.getPrice().doubleValue());
            doc.put("stock", spu.getStock());
            doc.put("status", spu.getStatus());
            doc.put("updatedAt", spu.getUpdatedAt() == null ? null : spu.getUpdatedAt().getTime());
            client.index(IndexRequest.of(r -> r.index(index)
                    .id(String.valueOf(spu.getId())).document(doc)));
        }
        log.info("[ES同步] 全量重建完成：index={}, docs={}", index, rows.size());
        return rows.size();
    }

    private static void putLong(Map<String, Object> doc, String key, String value) {
        if (value != null && !value.isBlank()) {
            doc.put(key, Long.valueOf(value));
        }
    }

    private static void putInt(Map<String, Object> doc, String key, String value) {
        if (value != null && !value.isBlank()) {
            doc.put(key, Integer.valueOf(value));
        }
    }
}
