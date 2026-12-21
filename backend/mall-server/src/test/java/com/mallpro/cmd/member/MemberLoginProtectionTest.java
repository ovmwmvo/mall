package com.mallpro.cmd.member;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mallpro.service.CaptchaService;
import com.mallpro.service.LoginGuardService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【C 端登录防护验收 · 验证码 + IP 维度限流】mall-server 侧
 *
 * 与后台 LoginProtectionTest 同构，覆盖业主登录入口：
 *   1. member.captcha 返回 SVG data URI，明文 4 位存 Redis，一次性校验
 *   2. 业主账号失败 2 次后：密码正确但不带验证码 → 400 请输入验证码；带对验证码 → 200
 *   3. IP 速率：同一 IP 第 6 次 member.login 请求 → 429 操作过于频繁；换 IP 正常
 *      （XFF 用「伪造前缀, 真实 IP」形式，验证取最后一段）
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.system-server.base-url=http://127.0.0.1:1",
        "mall.login.ip-limit-per-minute=5",
        "mall.login.ip-max-failures=10",
        "mall.login.max-failures=50",
        "mall.captcha.required-after-failures=2"
})
class MemberLoginProtectionTest {

    private static final String USERNAME = "protect-" + System.currentTimeMillis();

    @Autowired private MockMvc mvc;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private CaptchaService captchaService;
    @Autowired private LoginGuardService guard;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StringRedisTemplate redis;
    @Autowired private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        registerCmd.doCmd(Map.of("username", USERNAME, "password", "secret123",
                "tenantId", "1", "nickname", "防护测试"));
        guard.clear("member", "1:" + USERNAME);
    }

    @AfterEach
    void tearDown() {
        guard.clear("member", "1:" + USERNAME);
        guard.clear("ip", "198.51.100.41");
        guard.clear("ip", "198.51.100.51");
        guard.clear("ip", "198.51.100.52");
        redis.delete("login:ipRate:198.51.100.41");
        redis.delete("login:ipRate:198.51.100.51");
        redis.delete("login:ipRate:198.51.100.52");
        jdbcTemplate.update("DELETE FROM member_user WHERE username = ?", USERNAME);
    }

    @Test
    void memberCaptchaEndpointReturnsSvgAndVerifiesOnce() throws Exception {
        String body = mvc.perform(post("/app/member.captcha"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(body).get("data");
        String captchaId = data.get("captchaId").asText();
        assertTrue(data.get("image").asText().startsWith("data:image/svg+xml;base64,"));

        String code = redis.opsForValue().get(CaptchaService.KEY_PREFIX + captchaId);
        assertNotNull(code);
        assertEquals(4, code.length());
        assertTrue(captchaService.verify(captchaId, code.toLowerCase()));
        assertFalse(captchaService.verify(captchaId, code));
    }

    @Test
    void memberCaptchaRequiredAfterTwoFailures() throws Exception {
        String ip = "198.51.100.41";
        for (int i = 0; i < 2; i++) {
            mvc.perform(memberLoginReq(ip, "wrong-password"))
                    .andExpect(jsonPath("$.code").value(500))
                    .andExpect(jsonPath("$.msg").value("手机号或密码错误"));
        }
        assertEquals(2, guard.failureCount("member", "1:" + USERNAME));

        // 密码正确但不带验证码 → 400 请输入验证码（不消耗失败计数）
        mvc.perform(memberLoginReq(ip, "secret123"))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("请输入验证码"));
        assertEquals(2, guard.failureCount("member", "1:" + USERNAME));

        // 带对验证码 + 正确密码 → 200，失败计数清零
        Map<String, Object> c = captchaService.generate();
        String captchaId = (String) c.get("captchaId");
        String code = redis.opsForValue().get(CaptchaService.KEY_PREFIX + captchaId);
        mvc.perform(memberLoginReq(ip, "secret123")
                        .param("captchaId", captchaId)
                        .param("captchaCode", code))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").exists())
                .andExpect(jsonPath("$.data.userType").value("member"));
        assertEquals(0, guard.failureCount("member", "1:" + USERNAME));
    }

    @Test
    void memberLoginIpRateLimitBlocksSameIp() throws Exception {
        String ip = "198.51.100.51";
        for (int i = 0; i < 5; i++) {
            mvc.perform(memberLoginReq("203.0.113.77, " + ip, "secret123"))
                    .andExpect(jsonPath("$.code").value(200));
        }
        mvc.perform(memberLoginReq(ip, "secret123"))
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.msg").value("操作过于频繁，请 1 分钟后再试"));
        // 换 IP 不受影响
        mvc.perform(memberLoginReq("198.51.100.52", "secret123"))
                .andExpect(jsonPath("$.code").value(200));
    }

    private MockHttpServletRequestBuilder memberLoginReq(String xff, String password) {
        return post("/app/member.login")
                .header("X-Forwarded-For", xff)
                .param("username", USERNAME)
                .param("password", password)
                .param("tenantId", "1");
    }
}
