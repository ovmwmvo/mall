package com.mallpro.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.HitsMetadata;
import com.mallpro.common.PageResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 【ES 搜索单测】不依赖真实 ES，CI 环境也能跑。
 * 重点验证「降级是可靠兜底」：ES 挂了或开关关了，goods:list 仍可返回 MySQL 结果。
 */
@ExtendWith(MockitoExtension.class)
class GoodsSearchServiceTest {

    @Mock
    private ElasticsearchClient client;

    @Test
    void esExceptionFallsBackToMysql() throws Exception {
        when(client.search(any(SearchRequest.class), eq(Map.class)))
                .thenThrow(new RuntimeException("connection refused"));
        GoodsSearchService service = new GoodsSearchService(client, true, "mall_goods_spu");
        assertTrue(service.search(1, 10, "耳机").isEmpty());
    }

    @Test
    void disabledFallsBackWithoutCallingEs() {
        GoodsSearchService service = new GoodsSearchService(client, false, "mall_goods_spu");
        assertTrue(service.search(1, 10, "耳机").isEmpty());
        verifyNoInteractions(client);
    }

    @Test
    @SuppressWarnings("unchecked")
    void parsesEsHitsIntoGoodsSpu() throws Exception {
        SearchResponse<Map> response = mock(SearchResponse.class);
        HitsMetadata<Map> hits = mock(HitsMetadata.class);
        co.elastic.clients.elasticsearch.core.search.TotalHits metadata =
                mock(co.elastic.clients.elasticsearch.core.search.TotalHits.class);
        Hit<Map> hit = mock(Hit.class);
        when(hit.source()).thenReturn(Map.of(
                "id", 3L, "name", "耳机", "subtitle", "降噪蓝牙",
                "price", 300.0, "stock", 10, "status", 1));
        when(hits.hits()).thenReturn(List.of(hit));
        when(hits.total()).thenReturn(metadata);
        when(metadata.value()).thenReturn(1L);
        when(response.hits()).thenReturn(hits);
        when(client.search(any(SearchRequest.class), eq(Map.class))).thenReturn(response);

        GoodsSearchService service = new GoodsSearchService(client, true, "mall_goods_spu");
        Optional<PageResult<com.mallpro.entity.GoodsSpu>> result = service.search(1, 10, "耳机");
        assertTrue(result.isPresent());
        assertEquals(1L, result.get().getTotal());
        assertEquals("耳机", result.get().getRecords().get(0).getName());
        assertEquals(0, result.get().getRecords().get(0).getPrice().compareTo(
                new java.math.BigDecimal("300.0")));
    }
}
