package com.mallpro.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mallpro.service.CaptchaService;
import com.mallpro.service.LoginGuardService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【登录防护验收 · 验证码 + IP 维度限流】system-server 侧
 *
 * 用 @TestPropertySource 把阈值调小方便验证（生产默认值见 application.yml）：
 *   ip-limit-per-minute=5 （同 IP 每分钟最多 5 次登录请求）
 *   ip-max-failures=10    （同 IP 失败封禁调大：本类只验速率，IP 失败封禁见 IpFailureLockTest）
 *   max-failures=50       （账号维度调大，避免干扰 IP 维度用例）
 *   captcha.required-after-failures=2（账号失败 2 次后必须带验证码）
 *
 * 覆盖：
 *   1. auth.captcha 返回 SVG data URI，明文只存 Redis（4 位），一次性校验（忽略大小写）
 *   2. 失败 2 次后：即使密码正确，不带验证码也 400；验证码错 400；带对验证码才放行
 *   3. IP 速率：同一 IP 第 6 次请求 429「操作过于频繁」；XFF 伪造前缀不算数（取最后一段=网关追加）
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.login.ip-limit-per-minute=5",
        "mall.login.ip-max-failures=10",
        "mall.login.max-failures=50",
        "mall.captcha.required-after-failures=2"
})
class LoginProtectionTest {

    @Autowired private MockMvc mvc;
    @Autowired private CaptchaService captchaService;
    @Autowired private LoginGuardService guard;
    @Autowired private StringRedisTemplate redis;
    @Autowired private ObjectMapper objectMapper;

    private JdbcTemplate jdbcTemplate;

    @Autowired
    void setSystemDataSource(@Qualifier("systemDs") DataSource systemDs) {
        this.jdbcTemplate = new JdbcTemplate(systemDs);
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("UPDATE sys_user SET status=1 WHERE username='shopadmin' AND tenant_id=1 AND deleted=0");
        guard.clear("admin", "shopadmin");
    }

    @AfterEach
    void tearDown() {
        guard.clear("admin", "shopadmin");
        guard.clear("ip", "198.51.100.11");
        guard.clear("ip", "198.51.100.21");
        guard.clear("ip", "198.51.100.31");
        guard.clear("ip", "198.51.100.32");
        redis.delete("login:ipRate:198.51.100.11");
        redis.delete("login:ipRate:198.51.100.21");
        redis.delete("login:ipRate:198.51.100.31");
        redis.delete("login:ipRate:198.51.100.32");
    }

    @Test
    void captchaEndpointReturnsSvgAndVerifiesOnce() throws Exception {
        String body = mvc.perform(post("/app/auth.captcha"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(body).get("data");
        String captchaId = data.get("captchaId").asText();
        String image = data.get("image").asText();
        assertTrue(captchaId.length() >= 16);
        assertTrue(image.startsWith("data:image/svg+xml;base64,"), "应返回 SVG data URI");
        assertTrue(data.get("expireIn").asInt() > 0);

        // 明文只在 Redis：4 位、不含易混字符
        String code = redis.opsForValue().get(CaptchaService.KEY_PREFIX + captchaId);
        assertNotNull(code, "验证码明文必须写入 Redis");
        assertEquals(4, code.length());
        assertTrue(code.matches("[A-Z2-9]{4}"), "实际：" + code);

        // 一次性：第一次（忽略大小写）通过，第二次同 id 必失败
        assertTrue(captchaService.verify(captchaId, code.toLowerCase()));
        assertFalse(captchaService.verify(captchaId, code));
        assertFalse(captchaService.verify(captchaId, code));
    }

    @Test
    void captchaRequiredAfterTwoFailures() throws Exception {
        String ip = "198.51.100.11";
        // 前两次：不带验证码，正常累计失败（用户名错/密码错统一文案）
        for (int i = 0; i < 2; i++) {
            mvc.perform(loginReq(ip, "shopadmin", "wrong-password"))
                    .andExpect(jsonPath("$.code").value(500))
                    .andExpect(jsonPath("$.msg").value("用户名或密码错误"));
        }
        assertEquals(2, guard.failureCount("admin", "shopadmin"));

        // 达到阈值后：密码正确但不带验证码 → 400 请输入验证码（且不消耗失败次数）
        mvc.perform(loginReq(ip, "shopadmin", "123456"))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("请输入验证码"));
        assertEquals(2, guard.failureCount("admin", "shopadmin"));

        // 验证码错 → 400 验证码错误或已过期（同时记一次失败，且该 captchaId 已作废）
        Map<String, Object> c1 = captchaService.generate();
        mvc.perform(loginReq(ip, "shopadmin", "123456")
                        .param("captchaId", (String) c1.get("captchaId"))
                        .param("captchaCode", "0000"))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("验证码错误或已过期，请刷新后重试"));
        assertEquals(3, guard.failureCount("admin", "shopadmin"));

        // 换一张新验证码 + 正确答案 + 正确密码 → 200，账号失败计数清零
        Map<String, Object> c2 = captchaService.generate();
        String id2 = (String) c2.get("captchaId");
        String code2 = redis.opsForValue().get(CaptchaService.KEY_PREFIX + id2);
        mvc.perform(loginReq(ip, "shopadmin", "123456")
                        .param("captchaId", id2)
                        .param("captchaCode", code2))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").exists());
        assertEquals(0, guard.failureCount("admin", "shopadmin"));
    }

    @Test
    void ipRateLimitBlocksSameIpEvenWithSpoofedXffPrefix() throws Exception {
        String ip = "198.51.100.21";
        // 5 次成功登录都计数（成功不豁免速率窗口）；XFF 前缀伪造了别的 IP，取最后一段仍是本 IP
        for (int i = 0; i < 5; i++) {
            mvc.perform(loginReq("203.0.113.77, " + ip, "shopadmin", "123456"))
                    .andExpect(jsonPath("$.code").value(200));
        }
        // 第 6 次：429 操作过于频繁（在查库/BCrypt/验证码之前就挡掉）
        mvc.perform(loginReq(ip, "shopadmin", "123456"))
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.msg").value("操作过于频繁，请 1 分钟后再试"));
        // 换一个 IP 不受影响
        mvc.perform(loginReq("198.51.100.32", "shopadmin", "123456"))
                .andExpect(jsonPath("$.code").value(200));
    }

    /** 带 X-Forwarded-For 的登录请求：模拟网关转发（末尾 IP 才是真实对端） */
    private MockHttpServletRequestBuilder loginReq(String xff, String username, String password) {
        return post("/app/auth.login")
                .header("X-Forwarded-For", xff)
                .param("username", username)
                .param("password", password);
    }
}
