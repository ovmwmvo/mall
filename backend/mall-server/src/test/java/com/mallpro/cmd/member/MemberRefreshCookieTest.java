package com.mallpro.cmd.member;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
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
import org.springframework.test.web.servlet.MvcResult;
import com.mallpro.security.JwtUtil;
import com.mallpro.service.RefreshCookieService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【refresh httpOnly Cookie · 业主端验收】mall-server 侧（MockMvc 走完整 AppController）
 *
 * 与 RefreshCookieTest 同构，确认 C 端也走同一套入口层 Cookie 机制：
 *   1. member.login 下发 HttpOnly Cookie
 *   2. member.refresh 只带 Cookie 即 200 并轮换
 *   3. 无参数无 Cookie → 400
 *   4. member.logout 清 Cookie
 *   5. 显式参数仍可用（双轨兼容）
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "mall.system-server.base-url=http://127.0.0.1:1")
class MemberRefreshCookieTest {

    private static final String PREFIX = "cookietest-";

    @Autowired private MockMvc mvc;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StringRedisTemplate redis;

    private String username;
    private Long memberId;
    private final List<String> jtis = new ArrayList<>();
    private String accessToken;

    @BeforeEach
    void setUp() {
        username = PREFIX + System.currentTimeMillis();
        Map<?, ?> reg = (Map<?, ?>) registerCmd.doCmd(Map.of("username", username,
                "password", "secret123", "tenantId", "1", "nickname", "Cookie 测试"));
        memberId = ((Number) reg.get("id")).longValue();
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM member_user WHERE username = ?", username);
        String account = "1:" + username;
        redis.delete("login:fail:member:" + account);
        redis.delete("login:lock:member:" + account);
        redis.delete("jwt:revokeBefore:member:" + memberId);
        redis.delete("jwt:refreshUser:member:" + memberId);
        for (String jti : jtis) {
            String family = redis.opsForValue().get("jwt:refreshUsed:" + jti);
            if (family != null && !"legacy".equals(family)) redis.delete("jwt:refreshFamily:" + family);
            redis.delete("jwt:blacklist:" + jti);
            redis.delete("jwt:refresh:" + jti);
            redis.delete("jwt:refreshUsed:" + jti);
        }
        com.mallpro.security.UserContext.clear();
        com.mallpro.tenant.TenantContext.clear();
    }

    @Test
    void loginSetsHttpOnlyCookie() throws Exception {
        String setCookie = login().getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.contains(RefreshCookieService.COOKIE_NAME + "="), setCookie);
        assertTrue(setCookie.contains("HttpOnly"), setCookie);
        assertTrue(setCookie.contains("SameSite=Strict"), setCookie);
        assertTrue(setCookie.contains("Path=/app"), setCookie);
        assertTrue(setCookie.contains("Max-Age=604800"), setCookie);
    }

    @Test
    void refreshWorksWithCookieOnly() throws Exception {
        Cookie cookie = new Cookie(RefreshCookieService.COOKIE_NAME,
                data(login()).get("refreshToken").asText());
        MvcResult refreshed = mvc.perform(post("/app/member.refresh").cookie(cookie))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andReturn();
        String setCookie = refreshed.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.contains(RefreshCookieService.COOKIE_NAME + "="), setCookie);
    }

    @Test
    void refreshWithoutParamAndCookieIsRejected() throws Exception {
        mvc.perform(post("/app/member.refresh"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.msg").value("缺少参数：refreshToken"));
    }

    @Test
    void logoutClearsCookie() throws Exception {
        Cookie cookie = new Cookie(RefreshCookieService.COOKIE_NAME,
                data(login()).get("refreshToken").asText());
        MvcResult out = mvc.perform(post("/app/member.logout").cookie(cookie)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String setCookie = out.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("Max-Age=0"), setCookie);
    }

    @Test
    void explicitParamStillWorks() throws Exception {
        String rt = data(login()).get("refreshToken").asText();
        mvc.perform(post("/app/member.refresh").param("refreshToken", rt))
                .andExpect(jsonPath("$.code").value(200));
    }

    private MvcResult login() throws Exception {
        return mvc.perform(post("/app/member.login")
                        .param("username", username)
                        .param("password", "secret123")
                        .param("tenantId", "1"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
    }

    private JsonNode data(MvcResult r) throws Exception {
        JsonNode data = objectMapper.readTree(r.getResponse().getContentAsString()).get("data");
        assertNotNull(data);
        accessToken = data.get("token").asText();
        jtis.add(jwtUtil.parse(accessToken).getId());
        jtis.add(jwtUtil.parse(data.get("refreshToken").asText()).getId());
        return data;
    }
}
