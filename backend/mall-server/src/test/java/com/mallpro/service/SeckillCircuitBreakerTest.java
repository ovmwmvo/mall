package com.mallpro.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【第6期 D4 · 熔断器状态机验收】
 *
 * CLOSED → 连续失败 → OPEN → 冷却 → HALF_OPEN → 成功 → CLOSED
 */
class SeckillCircuitBreakerTest {

    private SeckillCircuitBreaker breaker;

    @BeforeEach
    void setUp() {
        breaker = new SeckillCircuitBreaker();
        ReflectionTestUtils.setField(breaker, "failureThreshold", 2);
        ReflectionTestUtils.setField(breaker, "cooldownMs", 50L);
        ReflectionTestUtils.setField(breaker, "halfOpenProbes", 1);
        breaker.reset();
    }

    @Test
    void shouldOpenAfterThresholdAndCloseAfterSuccess() throws InterruptedException {
        assertEquals(SeckillCircuitBreaker.State.CLOSED, breaker.state());
        assertTrue(breaker.allowRequest());

        breaker.recordFailure(new RuntimeException("1"));
        assertTrue(breaker.allowRequest(), "未到阈值还放行");
        breaker.recordFailure(new RuntimeException("2"));
        assertEquals(SeckillCircuitBreaker.State.OPEN, breaker.state());

        assertFalse(breaker.allowRequest(), "OPEN 期间拒绝请求");
        Thread.sleep(80);
        assertEquals(SeckillCircuitBreaker.State.HALF_OPEN, breaker.state());

        assertTrue(breaker.allowRequest(), "HALF_OPEN 放一个试探");
        assertFalse(breaker.allowRequest(), "试探名额用完就拒绝");
        breaker.recordSuccess();
        assertEquals(SeckillCircuitBreaker.State.CLOSED, breaker.state());
    }

    @Test
    void shouldReopenWhenHalfOpenProbeFails() throws InterruptedException {
        breaker.recordFailure(new RuntimeException("1"));
        breaker.recordFailure(new RuntimeException("2"));
        assertEquals(SeckillCircuitBreaker.State.OPEN, breaker.state());

        Thread.sleep(80);
        assertTrue(breaker.allowRequest());
        breaker.recordFailure(new RuntimeException("probe failed"));
        assertEquals(SeckillCircuitBreaker.State.OPEN, breaker.state(), "半开失败要重新熔断");
    }
}
