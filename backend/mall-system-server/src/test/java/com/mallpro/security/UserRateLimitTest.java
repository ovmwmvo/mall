package com.mallpro.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【M2-③ 用户维度限流 · system-server 侧】
 *
 * 用 @TestPropertySource 把桶调小（capacity=3、几乎不补桶）便于断言，同时打开签名开关，
 * 顺带验证「限流先于验签」：桶耗尽后即使不带签名头，也先返回 429 而非 401。
 *
 * 覆盖：
 *   1. 同一用户第 4 次请求 429「请求过于频繁，请稍后再试」，桶 key 带 TTL
 *   2. 不同用户桶独立（admin 被限不影响 shopadmin）
 *   3. 匿名请求按来源 IP 归桶，不同 IP 互不牵连
 *   4. 用户桶耗尽后不带签名头仍 429（顺序：限流 → 验签 → JWT）
 *   5. 登录/验证码/续期等已有专用限流的命令不计入用户桶
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.sign.enabled=true",
        "mall.ratelimit.user.enabled=true",
        "mall.ratelimit.user.capacity=3",
        "mall.ratelimit.user.refill-per-second=0.001",
        "mall.ratelimit.user.bucket-ttl-seconds=600"
})
class UserRateLimitTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JwtUtil jwtUtil;

    private final List<String> keys = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (String k : keys) redis.delete(k);
        UserContext.clear();
        com.mallpro.tenant.TenantContext.clear();
    }

    @Test
    void sameUserExceedsBucketThen429AndBucketHasTtl() throws Exception {
        String token = login("admin");
        String key = UserRateLimitFilter.PREFIX + jwtUtil.parse(token).get("userId") + ":auth.whoami";
        keys.add(key);

        for (int i = 0; i < 3; i++) {
            assertEquals(200, signedGet(token, "/app/auth.whoami"));
        }
        // 桶已耗尽：仍带同一用户的 Bearer（保证命中同一个用户桶），但不带签名头，
        // 应先命中限流而非签名失败（证明限流排在验签之前）
        String body = mvc.perform(get("/app/auth.whoami")
                .header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString();
        assertEquals(429, objectMapper.readTree(body).get("code").asInt());
        assertEquals("请求过于频繁，请稍后再试", objectMapper.readTree(body).get("msg").asText());

        Long ttl = redis.getExpire(key);
        assertTrue(ttl != null && ttl > 0 && ttl <= 600, "桶 TTL 异常：" + ttl);
    }

    @Test
    void differentUsersHaveIndependentBuckets() throws Exception {
        String admin = login("admin");
        String shop = login("shopadmin");
        keys.add(UserRateLimitFilter.PREFIX + jwtUtil.parse(admin).get("userId") + ":auth.whoami");
        keys.add(UserRateLimitFilter.PREFIX + jwtUtil.parse(shop).get("userId") + ":auth.whoami");

        for (int i = 0; i < 3; i++) assertEquals(200, signedGet(admin, "/app/auth.whoami"));
        assertEquals(429, signedGet(admin, "/app/auth.whoami"));
        assertEquals(200, signedGet(shop, "/app/auth.whoami"), "admin 的桶不应影响 shopadmin");
    }

    @Test
    void anonymousRequestsScopedByIp() throws Exception {
        String ipA = "203.0.113.10, 198.51.100.10";
        String ipB = "203.0.113.11, 198.51.100.11";
        keys.add(UserRateLimitFilter.PREFIX + "anon-198.51.100.10:auth.whoami");
        keys.add(UserRateLimitFilter.PREFIX + "anon-198.51.100.11:auth.whoami");

        for (int i = 0; i < 3; i++) {
            // 限流放行后，签名过滤器拒匿名请求 → 401 请求签名校验失败
            mvc.perform(get("/app/auth.whoami").header("X-Forwarded-For", ipA))
                    .andExpect(jsonPath("$.code").value(401))
                    .andExpect(jsonPath("$.msg").value("请求签名校验失败"));
        }
        mvc.perform(get("/app/auth.whoami").header("X-Forwarded-For", ipA))
                .andExpect(jsonPath("$.code").value(429));
        mvc.perform(get("/app/auth.whoami").header("X-Forwarded-For", ipB))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void loginAndCaptchaExcludedFromUserBucket() throws Exception {
        // auth.captcha 在免签也免用户桶列表里，连打 6 次（> capacity=3）不受用户桶影响
        for (int i = 0; i < 6; i++) {
            mvc.perform(post("/app/auth.captcha").header("X-Forwarded-For", "203.0.113.20, 198.51.100.20"))
                    .andExpect(jsonPath("$.code").value(200));
        }
        Long captchaTtl = redis.getExpire(UserRateLimitFilter.PREFIX + "anon-198.51.100.20:auth.captcha");
        assertTrue(captchaTtl == null || captchaTtl < 0, "免限流命令不应建用户桶：" + captchaTtl);
    }

    private String login(String username) throws Exception {
        MvcResult r = mvc.perform(post("/app/auth.login")
                        .param("username", username).param("password", "123456"))
                .andReturn();
        String body = r.getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertEquals(200, objectMapper.readTree(body).get("code").asInt(), body);
        return objectMapper.readTree(body).get("data").get("token").asText();
    }

    /** 带合法签名的 GET，规范串与 RequestSignFilter 一致。 */
    private int signedGet(String token, String uri) throws Exception {
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = UUID.randomUUID().toString().replace("-", "");
        String canonical = "GET\n" + uri + "\n\n" + ts + "\n" + nonce;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] bytes = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xff));

        String body = mvc.perform(get(uri)
                        .header("Authorization", "Bearer " + token)
                        .header(RequestSignFilter.HEADER_SIGN, sb.toString())
                        .header(RequestSignFilter.HEADER_TIMESTAMP, ts)
                        .header(RequestSignFilter.HEADER_NONCE, nonce))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("code").asInt();
    }
}
