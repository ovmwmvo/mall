package com.mallpro.cmd.member;

import com.mallpro.common.BizException;
import com.mallpro.service.CaptchaService;
import com.mallpro.service.LoginGuardService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【P2-5 · 登录命令防爆破 + 验证码联动集成测试】
 * 验证 MemberLoginCmd 真正接上了 LoginGuardService 与 CaptchaService：
 *   - 失败达到 mall.captcha.required-after-failures（默认 2）后，不带验证码直接 400（且不累计失败）
 *   - 带上验证码继续猜错 → 达到 max-failures 锁定；锁定后即使用正确密码也被拒（429）
 *   - 登录成功清零账号失败计数
 */
@SpringBootTest
@TestPropertySource(properties = {
        "mall.login.max-failures=3",
        "mall.login.lock-minutes=1",
        "mall.login.fail-window-minutes=2",
        "mall.captcha.required-after-failures=2"
})
class LoginBruteForceTest {

    private static final String USERNAME = "brute-" + System.currentTimeMillis();

    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private MemberLoginCmd loginCmd;
    @Autowired private LoginGuardService guard;
    @Autowired private CaptchaService captchaService;
    @Autowired private StringRedisTemplate redis;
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
        // 阈值（2）之前：不需要验证码，每次都累计失败
        for (int i = 0; i < 2; i++) {
            assertThrows(BizException.class, () -> loginCmd.doCmd(bad));
        }
        assertEquals(2, guard.failureCount("member", "1:" + USERNAME));

        // 达到阈值后：不带验证码 → 400 请输入验证码，且不消耗失败次数
        BizException noCaptcha = assertThrows(BizException.class, () -> loginCmd.doCmd(bad));
        assertEquals(400, noCaptcha.getCode());
        assertEquals("请输入验证码", noCaptcha.getMessage());
        assertEquals(2, guard.failureCount("member", "1:" + USERNAME), "缺验证码不累计失败");

        // 带上正确验证码但密码仍错 → 第 3 次失败触发账号锁定（max-failures=3）
        BizException locked = assertThrows(BizException.class,
                () -> loginCmd.doCmd(withCaptcha(bad)));
        assertEquals(429, locked.getCode());
        assertTrue(locked.getMessage().contains("失败次数过多"), "实际：" + locked.getMessage());

        // 下一次即使用正确密码，也应因锁定被拒（code 429）
        BizException ex = assertThrows(BizException.class, () -> loginCmd.doCmd(goodLogin));
        assertEquals(429, ex.getCode());
        assertTrue(ex.getMessage().contains("失败次数过多"), "实际：" + ex.getMessage());
    }

    /**
     * 给登录参数补上一张合法验证码：调 CaptchaService 生成，再从 Redis 读回答案（测试专用「作弊」）。
     * 验证码明文只在服务端，接口只回图片——这里直接读 Redis 模拟「人眼识别正确」。
     */
    private Map<String, String> withCaptcha(Map<String, String> base) {
        Map<String, Object> captcha = captchaService.generate();
        String captchaId = (String) captcha.get("captchaId");
        String code = redis.opsForValue().get(CaptchaService.KEY_PREFIX + captchaId);
        assertNotNull(code, "验证码必须已写入 Redis");
        Map<String, String> params = new HashMap<>(base);
        params.put("captchaId", captchaId);
        params.put("captchaCode", code);
        return params;
    }
}
