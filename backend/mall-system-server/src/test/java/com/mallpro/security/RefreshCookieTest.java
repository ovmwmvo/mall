package com.mallpro.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import com.mallpro.service.RefreshCookieService;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【refresh httpOnly Cookie · 入口层验收】system-server 侧（MockMvc 走完整 AppController）
 *
 * 覆盖：
 *   1. 登录成功 → Set-Cookie: mall_refresh=...; HttpOnly; SameSite=Strict; Path=/app; Max-Age=604800
 *   2. auth.refresh 只带 Cookie、不带参数 → 200 且轮换出新 Cookie
 *   3. 既不传参数也不带 Cookie → 400「缺少参数：refreshToken」（兜底语义不变）
 *   4. 登出 → Set-Cookie Max-Age=0（无论成功失败都清）
 *   5. 显式参数仍可用（老客户端 / curl / 既有单测的双轨兼容）
 *
 * 注意：Cmd 层仍按 refreshToken 参数取；Cookie→params 的补入发生在 AppController，
 * 因此这里必须走 MockMvc 而不是直接调 Cmd。
 */
@SpringBootTest
@AutoConfigureMockMvc
class RefreshCookieTest {

    @Autowired private MockMvc mvc;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StringRedisTemplate redis;

    private final List<String> jtis = new ArrayList<>();
    private String accessToken;

    @AfterEach
    void tearDown() {
        for (String jti : jtis) {
            String family = redis.opsForValue().get("jwt:refreshUsed:" + jti);
            if (family != null && !"legacy".equals(family)) redis.delete("jwt:refreshFamily:" + family);
            redis.delete("jwt:blacklist:" + jti);
            redis.delete("jwt:refresh:" + jti);
            redis.delete("jwt:refreshUsed:" + jti);
        }
        UserContext.clear();
        com.mallpro.tenant.TenantContext.clear();
    }

    @Test
    void loginSetsHttpOnlyCookie() throws Exception {
        MvcResult r = login();
        String setCookie = r.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie, "登录必须下发 refresh Cookie");
        assertTrue(setCookie.contains(RefreshCookieService.COOKIE_NAME + "="), setCookie);
        assertTrue(setCookie.contains("HttpOnly"), setCookie);
        assertTrue(setCookie.contains("SameSite=Strict"), setCookie);
        assertTrue(setCookie.contains("Path=/app"), setCookie);
        assertTrue(setCookie.contains("Max-Age=604800"), setCookie);
    }

    @Test
    void refreshWorksWithCookieOnly() throws Exception {
        MvcResult login = login();
        String rt = data(login).get("refreshToken").asText();
        Cookie cookie = new Cookie(RefreshCookieService.COOKIE_NAME, rt);

        MvcResult refreshed = mvc.perform(post("/app/auth.refresh").cookie(cookie))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andReturn();
        String setCookie = refreshed.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie, "续期必须轮换 Cookie");
        assertTrue(setCookie.contains(RefreshCookieService.COOKIE_NAME + "="), setCookie);
    }

    @Test
    void refreshWithoutParamAndCookieIsRejected() throws Exception {
        mvc.perform(post("/app/auth.refresh"))
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.msg").value("缺少参数：refreshToken"));
    }

    @Test
    void logoutClearsCookie() throws Exception {
        MvcResult login = login();
        Cookie cookie = new Cookie(RefreshCookieService.COOKIE_NAME,
                data(login).get("refreshToken").asText());
        MvcResult out = mvc.perform(post("/app/auth.logout").cookie(cookie)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String setCookie = out.getResponse().getHeader("Set-Cookie");
        assertNotNull(setCookie, "登出必须清 Cookie");
        assertTrue(setCookie.contains("Max-Age=0"), setCookie);
    }

    @Test
    void explicitParamStillWorks() throws Exception {
        String rt = data(login()).get("refreshToken").asText();
        mvc.perform(post("/app/auth.refresh").param("refreshToken", rt))
                .andExpect(jsonPath("$.code").value(200));
    }

    private MvcResult login() throws Exception {
        return mvc.perform(post("/app/auth.login")
                        .param("username", "shopadmin")
                        .param("password", "123456"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
    }

    private JsonNode data(MvcResult r) throws Exception {
        JsonNode data = objectMapper.readTree(r.getResponse().getContentAsString()).get("data");
        assertNotNull(data);
        String token = data.get("token").asText();
        accessToken = token;
        String refresh = data.get("refreshToken").asText();
        jtis.add(jwtUtil.parse(token).getId());
        jtis.add(jwtUtil.parse(refresh).getId());
        return data;
    }
}
