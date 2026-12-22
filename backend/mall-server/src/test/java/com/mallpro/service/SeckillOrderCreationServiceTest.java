package com.mallpro.service;

import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.mq.SeckillOrderMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.dao.QueryTimeoutException;

import java.math.BigDecimal;
import java.sql.SQLTimeoutException;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;

/**
 * 【第6期 D4 · 单条 SQL 超时验收】
 *
 * 模拟驱动抛出的 SQLTimeoutException（被 Spring 翻译成 QueryTimeoutException），
 * 验证建单服务不会把它吞掉当成"幂等跳过"，而是抛 SeckillSqlTimeoutException
 * 让消费端重试 / 补偿端记一笔继续。
 */
@SpringBootTest
class SeckillOrderCreationServiceTest {

    @Autowired
    private SeckillOrderCreationService service;

    @MockitoSpyBean
    private TradeOrderMapper mapper;

    @Test
    void shouldThrowTimeoutException() {
        doThrow(new QueryTimeoutException("query timed out", new SQLTimeoutException("timeout")))
                .when(mapper).selectBySeckillKeyWithTimeout("1_999");

        SeckillOrderMessage message = SeckillOrderMessage.of(
                1L, 999L, 0L, "1_999", new BigDecimal("199.00"));

        assertThrows(SeckillSqlTimeoutException.class, () -> service.createOrderIfAbsent(message));
    }
}
