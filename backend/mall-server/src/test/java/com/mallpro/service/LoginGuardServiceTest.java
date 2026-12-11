package com.mallpro.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【P2-5 登录防爆破 · 服务单测】
 * 用真实 Redis（@SpringBootTest）验证计数/锁定/清零的端到端行为。
 * 测试用独立账号名（test_guard_*）避免碰真实用户，结束后清理 key。
 */
@SpringBootTest
@TestPropertySource(properties = {
        "mall.login.max-failures=3",
        "mall.login.lock-minutes=1",
        "mall.login.fail-window-minutes=2"
})
class LoginGuardServiceTest {

    @Autowired LoginGuardService guard;
    @Autowired StringRedisTemplate redis;

    private static final String DIM = "test";
    private static final String ACC = "guard_test_account";

    @BeforeEach
    void setUp() {
        guard.clear(DIM, ACC);
    }

    @AfterEach
    void tearDown() {
        guard.clear(DIM, ACC);
    }

    @Test
    void countsFailuresUntilThreshold() {
        assertFalse(guard.recordFailure(DIM, ACC));   // 第 1 次
        assertEquals(1, guard.failureCount(DIM, ACC));
        assertFalse(guard.recordFailure(DIM, ACC));   // 第 2 次
        assertEquals(2, guard.failureCount(DIM, ACC));
        assertTrue(guard.recordFailure(DIM, ACC));    // 第 3 次达阈值 → 锁定
        assertEquals(0, guard.failureCount(DIM, ACC), "锁定时计数 key 应被清除");
    }

    @Test
    void lockedAccountHasTtlAndBlocks() {
        guard.recordFailure(DIM, ACC);
        guard.recordFailure(DIM, ACC);
        guard.recordFailure(DIM, ACC);                // 触发锁定
        long seconds = guard.lockedSeconds(DIM, ACC);
        assertTrue(seconds > 0 && seconds <= 60, "锁定剩余秒数应在 (0,60]，实际 " + seconds);
    }

    @Test
    void clearResetsBothCountAndLock() {
        guard.recordFailure(DIM, ACC);
        guard.recordFailure(DIM, ACC);
        guard.recordFailure(DIM, ACC);                // 已锁定
        guard.clear(DIM, ACC);                        // 模拟登录成功
        assertEquals(0, guard.failureCount(DIM, ACC));
        assertEquals(0, guard.lockedSeconds(DIM, ACC));
    }

    @Test
    void accountsAreIsolated() {
        String other = ACC + "_other";
        guard.recordFailure(DIM, ACC);
        guard.recordFailure(DIM, ACC);
        assertEquals(2, guard.failureCount(DIM, ACC));
        assertEquals(0, guard.failureCount(DIM, other), "不同账号的计数必须隔离");
        assertEquals(0, guard.lockedSeconds(DIM, other));
        redis.delete("login:fail:" + DIM + ":" + other);  // 清理
    }

    @Test
    void dimensionsAreIsolated() {
        guard.recordFailure(DIM, ACC);
        assertEquals(1, guard.failureCount(DIM, ACC));
        assertEquals(0, guard.failureCount("other_dim", ACC), "不同维度（如 admin/member）必须隔离");
        redis.delete("login:fail:other_dim:" + ACC);
    }
}
