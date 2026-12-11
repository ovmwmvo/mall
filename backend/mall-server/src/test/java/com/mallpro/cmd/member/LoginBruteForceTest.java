package com.mallpro.cmd.member;

import com.mallpro.common.BizException;
import com.mallpro.service.LoginGuardService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【P2-5 · 登录命令防爆破集成测试】
 * 验证 MemberLoginCmd 真正接上了 LoginGuardService：
 * 连续猜错达到阈值后，即使用正确密码也被拒（锁定优先于密码校验）。
 */
@SpringBootTest
@TestPropertySource(properties = {
        "mall.login.max-failures=3",
        "mall.login.lock-minutes=1",
        "mall.login.fail-window-minutes=2"
})
class LoginBruteForceTest {

    private static final String USERNAME = "brute-" + System.currentTimeMillis();

    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private MemberLoginCmd loginCmd;
    @Autowired private LoginGuardService guard;
    @Autowired private JdbcTemplate jdbcTemplate;

    /** 读实际配置阈值，测试跟着配置走，不硬编码次数。 */
    @Value("${mall.login.max-failures:5}") private int maxFailures;

    private Map<String, String> goodLogin;

    @BeforeEach
    void setUp() {
        registerCmd.doCmd(Map.of("username", USERNAME, "password", "secret123",
                "tenantId", "1", "nickname", "防爆破测试"));
        goodLogin = Map.of("username", USERNAME, "password", "secret123", "tenantId", "1");
        guard.clear("member", "1:" + USERNAME);
    }

    @AfterEach
    void tearDown() {
        guard.clear("member", "1:" + USERNAME);
        jdbcTemplate.update("DELETE FROM member_user WHERE username = ?", USERNAME);
    }

    @Test
    void successClearsFailureCount() {
        Map<String, String> bad = Map.of("username", USERNAME, "password", "wrong1", "tenantId", "1");
        assertThrows(BizException.class, () -> loginCmd.doCmd(bad));
        assertEquals(1, guard.failureCount("member", "1:" + USERNAME));

        assertDoesNotThrow(() -> loginCmd.doCmd(goodLogin));   // 成功
        assertEquals(0, guard.failureCount("member", "1:" + USERNAME), "成功后必须清零");
    }

    @Test
    void correctPasswordRejectedAfterLockout() {
        Map<String, String> bad = Map.of("username", USERNAME, "password", "wrong1", "tenantId", "1");
        // 连续错 maxFailures 次（读实际配置，不硬编码）。
        // 每次失败都抛 BizException：前 N-1 次是"手机号或密码错误"，第 N 次触发锁定变 429。
        for (int i = 0; i < maxFailures; i++) {
            assertThrows(BizException.class, () -> loginCmd.doCmd(bad));
        }

        // 下一次即使用正确密码，也应因锁定被拒（code 429）
        BizException ex = assertThrows(BizException.class, () -> loginCmd.doCmd(goodLogin));
        assertEquals(429, ex.getCode());
        assertTrue(ex.getMessage().contains("失败次数过多"), "实际：" + ex.getMessage());
    }
}
