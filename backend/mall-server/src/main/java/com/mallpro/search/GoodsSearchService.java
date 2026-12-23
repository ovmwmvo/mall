package com.mallpro.search;

import com.mallpro.common.PageResult;
import com.mallpro.entity.GoodsSpu;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 【ES 搜索 · goods:list 主查询路径】
 *
 * 设计原则（MySQL 仍是真相源）：
 *   - 写入/事务/详情仍走 MySQL；只有列表搜索走 ES 倒排索引。
 *   - 商品变更由发布器发 Redis Stream 事件，mall-job-server 异步同步 ES 索引。
 *   - ES 不可用时**自动降级回 MySQL**，搜索是增强而不是单点——
 *     这正是把 ES 放进电商链路时最基本的高可用约束。
 *
 * 查询语义与原来的 MyBatis-Plus `LIKE name` 保持一致（status=1、按 id 升序），
 * 用 wildcard 精确模拟子串匹配；生产环境应安装 IK 分词器后改用 match_phrase，
 * 以获得相关性打分和更好的查询性能。
 */
@Slf4j
@Service
public class GoodsSearchService {

    private final ElasticsearchClient client;
    private final boolean enabled;
    private final String index;

    public GoodsSearchService(ElasticsearchClient client,
                              @Value("${mall.search.es.enabled:true}") boolean enabled,
                              @Value("${mall.search.es.index:mall_goods_spu}") String index) {
        this.client = client;
        this.enabled = enabled;
        this.index = index;
    }

    /**
     * 从 ES 搜索上架商品。
     * 返回 Optional.empty() 表示应降级回 MySQL（开关关闭、ES 不可用或查询异常）。
     */
    public Optional<PageResult<GoodsSpu>> search(long pageNum, long pageSize, String name) {
        if (!enabled) {
            return Optional.empty();
        }
        try {
            Query query = Query.of(q -> q.bool(b -> {
                b.filter(f -> f.term(t -> t.field("status").value(1)));
                if (name != null && !name.isBlank()) {
                    // wildcard 等价于 SQL LIKE '%name%'，避免标准分析器按单字切分中文造成误召回
                    b.must(m -> m.wildcard(w -> w.field("name")
                            .value("*" + name + "*")
                            .caseInsensitive(true)));
                }
                return b;
            }));

            SearchRequest request = SearchRequest.of(r -> r
                    .index(index)
                    .from((int) ((pageNum - 1) * pageSize))
                    .size((int) pageSize)
                    .query(query)
                    .sort(s -> s.field(f -> f.field("id").order(SortOrder.Asc))));

            SearchResponse<Map> response = client.search(request, Map.class);
            List<GoodsSpu> rows = new ArrayList<>();
            for (Hit<Map> hit : response.hits().hits()) {
                if (hit.source() != null) {
                    rows.add(fromSource(hit.source()));
                }
            }
            long total = response.hits().total() != null ? response.hits().total().value() : rows.size();
            return Optional.of(PageResult.of(rows, total, pageNum, pageSize));
        } catch (Exception e) {
            // 连接拒绝、索引不存在、超时等一概降级，不让搜索成为全站故障点
            log.warn("[ES搜索] 不可用，降级回 MySQL：index={}, err={}", index, e.getMessage());
            return Optional.empty();
        }
    }

    /** ES 文档 Map → GoodsSpu 实体（只还原列表页需要的字段）。 */
    static GoodsSpu fromSource(Map<String, Object> src) {
        GoodsSpu spu = new GoodsSpu();
        spu.setId(asLong(src.get("id")));
        spu.setTenantId(asLong(src.get("tenantId")));
        spu.setCategoryId(asLong(src.get("categoryId")));
        spu.setName(asString(src.get("name")));
        spu.setSubtitle(asString(src.get("subtitle")));
        spu.setMainImage(asString(src.get("mainImage")));
        Object price = src.get("price");
        if (price != null) {
            spu.setPrice(new BigDecimal(price.toString()));
        }
        spu.setStock(asInt(src.get("stock")));
        spu.setStatus(asInt(src.get("status")));
        Object updatedAt = src.get("updatedAt");
        if (updatedAt instanceof Number n) {
            spu.setUpdatedAt(new Date(n.longValue()));
        } else if (updatedAt instanceof String s && !s.isBlank()) {
            try {
                spu.setUpdatedAt(Date.from(LocalDateTime.parse(s.replace(' ', 'T'))
                        .atZone(ZoneId.systemDefault()).toInstant()));
            } catch (Exception ignored) {
                // 时间字段只做展示辅助，解析失败不阻断搜索
            }
        }
        return spu;
    }

    private static Long asLong(Object o) {
        return o == null ? null : Long.valueOf(o.toString());
    }

    private static Integer asInt(Object o) {
        return o == null ? null : Integer.valueOf(o.toString());
    }

    private static String asString(Object o) {
        return o == null ? null : o.toString();
    }
}
