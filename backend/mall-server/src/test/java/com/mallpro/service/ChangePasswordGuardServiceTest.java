package com.mallpro.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 【改密接口防爆破 · 服务单测】真实 Redis（@SpringBootTest）。
 * 用独立 userId 避免碰真实用户；阈值 3、锁 1 分钟；测完清理 key。
 */
@SpringBootTest
@TestPropertySource(properties = {
        "mall.password.change.max-failures=3",
        "mall.password.change.lock-minutes=1",
        "mall.password.change.fail-window-minutes=2"
})
class ChangePasswordGuardServiceTest {

    @Autowired ChangePasswordGuardService guard;

    private static final String TYPE = "test";
    private static final Long UID = 999999L;

    @BeforeEach
    void setUp() { guard.clear(TYPE, UID); }

    @AfterEach
    void tearDown() { guard.clear(TYPE, UID); }

    @Test
    void countsFailuresUntilThreshold() {
        assertFalse(guard.recordFailure(TYPE, UID));
        assertEquals(1, guard.failureCount(TYPE, UID));
        assertFalse(guard.recordFailure(TYPE, UID));
        assertEquals(2, guard.failureCount(TYPE, UID));
        assertTrue(guard.recordFailure(TYPE, UID));   // 第 3 次达阈值 → 锁定
        assertEquals(0, guard.failureCount(TYPE, UID)); // 计数已清，锁定期内不再累加
        assertTrue(guard.lockedSeconds(TYPE, UID) > 0);
    }

    @Test
    void clearResetsLockAndCount() {
        guard.recordFailure(TYPE, UID);
        guard.recordFailure(TYPE, UID);
        guard.recordFailure(TYPE, UID);
        assertTrue(guard.lockedSeconds(TYPE, UID) > 0);
        guard.clear(TYPE, UID);
        assertEquals(0, guard.lockedSeconds(TYPE, UID));
        assertEquals(0, guard.failureCount(TYPE, UID));
    }
}
