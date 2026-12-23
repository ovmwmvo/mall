package com.mallpro.cmd.member;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mallpro.security.RequestSignFilter;
import com.mallpro.security.UserContext;
import com.mallpro.security.UserRateLimitFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【M2-③ 用户维度限流 · 业主端 mall-server 侧】与 UserRateLimitTest 同构。
 * 每个用例注册两个临时业主，验证同一业主超限 429、不同业主桶独立、匿名按 IP 归桶。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.sign.enabled=true",
        "mall.ratelimit.user.enabled=true",
        "mall.ratelimit.user.capacity=3",
        "mall.ratelimit.user.refill-per-second=0.001",
        "mall.ratelimit.user.bucket-ttl-seconds=600",
        "mall.system-server.base-url=http://127.0.0.1:1"
})
class MemberUserRateLimitTest {

    @Autowired private MockMvc mvc;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StringRedisTemplate redis;

    private String userA;
    private String userB;
    private final List<String> keys = new ArrayList<>();

    @BeforeEach
    void setUp() {
        String p = String.valueOf(System.currentTimeMillis());
        userA = "ratelimit-a-" + p;
        userB = "ratelimit-b-" + p;
        for (String u : List.of(userA, userB)) {
            registerCmd.doCmd(Map.of("username", u, "password", "secret123",
                    "tenantId", "1", "nickname", "限流测试"));
        }
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM member_user WHERE username IN (?, ?)", userA, userB);
        for (String k : keys) redis.delete(k);
        UserContext.clear();
        com.mallpro.tenant.TenantContext.clear();
    }

    @Test
    void sameMemberExceedsBucketAndOtherMemberUnaffected() throws Exception {
        String tokenA = login(userA);
        String tokenB = login(userB);
        String keyA = UserRateLimitFilter.PREFIX + jwtUserId(tokenA) + ":address:list";
        String keyB = UserRateLimitFilter.PREFIX + jwtUserId(tokenB) + ":address:list";
        keys.add(keyA);
        keys.add(keyB);

        for (int i = 0; i < 3; i++) assertEquals(200, signedGet(tokenA, "/app/address:list"));
        // 继续保持同一业主身份（同一个用户桶），验证 429
        String body = mvc.perform(get("/app/address:list")
                .header("Authorization", "Bearer " + tokenA)).andReturn().getResponse().getContentAsString();
        assertEquals(429, objectMapper.readTree(body).get("code").asInt());
        assertEquals("请求过于频繁，请稍后再试", objectMapper.readTree(body).get("msg").asText());

        Long ttl = redis.getExpire(keyA);
        assertTrue(ttl != null && ttl > 0 && ttl <= 600, "桶 TTL 异常：" + ttl);
        assertEquals(200, signedGet(tokenB, "/app/address:list"), "另一业主的桶应独立");
    }

    @Test
    void anonymousRequestsScopedByIp() throws Exception {
        String ipA = "203.0.113.30, 198.51.100.30";
        String ipB = "203.0.113.31, 198.51.100.31";
        keys.add(UserRateLimitFilter.PREFIX + "anon-198.51.100.30:address:list");
        keys.add(UserRateLimitFilter.PREFIX + "anon-198.51.100.31:address:list");

        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/app/address:list").header("X-Forwarded-For", ipA))
                    .andExpect(jsonPath("$.code").value(401))
                    .andExpect(jsonPath("$.msg").value("请求签名校验失败"));
        }
        mvc.perform(get("/app/address:list").header("X-Forwarded-For", ipA))
                .andExpect(jsonPath("$.code").value(429));
        mvc.perform(get("/app/address:list").header("X-Forwarded-For", ipB))
                .andExpect(jsonPath("$.code").value(401));
    }

    private String login(String username) throws Exception {
        MvcResult r = mvc.perform(post("/app/member.login")
                        .param("username", username).param("password", "secret123").param("tenantId", "1"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode data = objectMapper.readTree(r.getResponse().getContentAsString()).get("data");
        return data.get("token").asText();
    }

    private String jwtUserId(String token) throws Exception {
        String seg = token.split("\\.")[1];
        seg += "=".repeat((4 - seg.length() % 4) % 4);
        String payload = new String(java.util.Base64.getUrlDecoder().decode(seg), StandardCharsets.UTF_8);
        return objectMapper.readTree(payload).get("userId").asText();
    }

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
