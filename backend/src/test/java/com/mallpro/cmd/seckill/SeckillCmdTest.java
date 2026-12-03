package com.mallpro.cmd.seckill;

import com.mallpro.common.BizException;
import com.mallpro.mq.SeckillMqProducer;
import com.mallpro.mq.SeckillOrderMessage;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.service.RateLimitService;
import com.mallpro.service.SeckillService;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.stream.RecordId;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 【第6期 D3 · 生产端单元测试】
 *
 * 验证 SeckillCmd 的三条路径：
 *   1. 抢到 → 发消息、不建订单、返回 QUEUED
 *   2. 发消息失败 → 回补库存，不产生少卖
 *   3. 重复抢 → 直接拒绝，不碰 MQ
 *
 * 纯 Mockito 测试，不依赖 Redis/MySQL，跑得快。
 */
@ExtendWith(MockitoExtension.class)
class SeckillCmdTest {

    @Mock
    private SeckillService seckillService;
    @Mock
    private RateLimitService rateLimitService;
    @Mock
    private SeckillMqProducer mqProducer;

    private SeckillCmd cmd;

    @BeforeEach
    void setUp() {
        cmd = new SeckillCmd(seckillService, rateLimitService, mqProducer);
        LoginUser user = new LoginUser();
        user.setUserId(42L);
        user.setTenantId(1L);
        UserContext.set(user);
        TenantContext.set(1L);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldSendMessageInsteadOfCreatingOrder() {
        when(rateLimitService.tryAcquire(anyString(), anyInt(), anyDouble())).thenReturn(1L);
        when(seckillService.trySeckill(1L, 42L)).thenReturn(1L);
        when(mqProducer.send(any(SeckillOrderMessage.class))).thenReturn(RecordId.of("1-0"));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) cmd.doCmd(Map.of("spuId", "1"));

        assertEquals("QUEUED", result.get("status"));
        assertNotNull(result.get("orderNo"));
        assertEquals("1-0", result.get("messageId"));

        verify(mqProducer, times(1)).send(any(SeckillOrderMessage.class));
        verify(seckillService, never()).compensate(anyLong(), anyLong());
    }

    @Test
    void shouldCompensateWhenSendFails() {
        when(rateLimitService.tryAcquire(anyString(), anyInt(), anyDouble())).thenReturn(1L);
        when(seckillService.trySeckill(1L, 42L)).thenReturn(1L);
        when(mqProducer.send(any(SeckillOrderMessage.class))).thenThrow(new RuntimeException("Redis down"));

        BizException e = assertThrows(BizException.class,
                () -> cmd.doCmd(Map.of("spuId", "1")));
        assertTrue(e.getMessage().contains("繁忙"));

        verify(seckillService, times(1)).compensate(1L, 42L);
    }

    @Test
    void shouldRejectDuplicateWithoutSending() {
        when(rateLimitService.tryAcquire(anyString(), anyInt(), anyDouble())).thenReturn(1L);
        when(seckillService.trySeckill(1L, 42L)).thenReturn(-1L);

        BizException e = assertThrows(BizException.class,
                () -> cmd.doCmd(Map.of("spuId", "1")));
        assertTrue(e.getMessage().contains("已参与过秒杀"));

        verify(mqProducer, never()).send(any());
        verify(seckillService, never()).compensate(anyLong(), anyLong());
    }
}
