package com.mallpro.search;

import com.mallpro.common.PageResult;
import com.mallpro.entity.GoodsSpu;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.query_dsl.TextQueryType;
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
 * 查询语义（2026-12-24 IK 分词升级）：status=1；有关键词时用 IK 的 multi_match
 * （name 权重 3、subtitle 权重 1，查询期跟随字段 ik_max_word）按相关性分降序 + id 升序，
 * 无关键词时仍按 id 升序；ES 不可用时自动降级 MySQL，行为不变。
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
        return searchWithStatus(pageNum, pageSize, name, "1");
    }

    /** 后台管理列表：status 支持 1(上架) / 0(下架) / all(全部)，买家入口固定传 1。 */
    public Optional<PageResult<GoodsSpu>> searchWithStatus(long pageNum, long pageSize, String name, String status) {
        if (!enabled) {
            return Optional.empty();
        }
        try {
            boolean hasKeyword = name != null && !name.isBlank();
            boolean filterStatus = !"all".equals(status);
            int statusValue = filterStatus ? Integer.parseInt(status) : 0;
            Query query = Query.of(q -> q.bool(b -> {
                if (filterStatus) {
                    b.filter(f -> f.term(t -> t.field("status").value(statusValue)));
                }
                if (hasKeyword) {
                    // 查询期跟随字段 search_analyzer=ik_max_word，与索引粒度一致，避免整词漏召回
                    b.must(m -> m.multiMatch(mm -> mm
                            .query(name)
                            .fields("name^3", "subtitle")
                            .type(TextQueryType.BestFields)));
                }
                return b;
            }));

            SearchRequest.Builder req = new SearchRequest.Builder()
                    .index(index)
                    .from((int) ((pageNum - 1) * pageSize))
                    .size((int) pageSize)
                    .query(query);
            if (hasKeyword) {
                req.sort(s -> s.score(sc -> sc.order(SortOrder.Desc)))
                   .sort(s -> s.field(f -> f.field("id").order(SortOrder.Asc)));
            } else {
                req.sort(s -> s.field(f -> f.field("id").order(SortOrder.Asc)));
            }
            SearchRequest request = req.build();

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
