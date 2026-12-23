package com.mallpro.cmd.member;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【M2-③ 设备维度限流 · 业主端】与 DeviceRateLimitTest 同构：
 * 同一 X-Device-Id 下换业主账号仍受设备桶约束，换设备恢复。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.ratelimit.user.capacity=100",
        "mall.ratelimit.user.refill-per-second=10",
        "mall.ratelimit.device.enabled=true",
        "mall.ratelimit.device.capacity=3",
        "mall.ratelimit.device.refill-per-second=0.001",
        "mall.ratelimit.device.bucket-ttl-seconds=600",
        "mall.system-server.base-url=http://127.0.0.1:1"
})
class MemberDeviceRateLimitTest {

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
        userA = "devrate-a-" + p;
        userB = "devrate-b-" + p;
        for (String u : List.of(userA, userB)) {
            registerCmd.doCmd(Map.of("username", u, "password", "secret123",
                    "tenantId", "1", "nickname", "设备限流测试"));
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
    void sameDeviceAcrossMembersHitsDeviceBucket() throws Exception {
        String tokenA = login(userA);
        String tokenB = login(userB);
        String device = "device-member-abcdef123";
        keys.add(UserRateLimitFilter.DEVICE_PREFIX + device + ":address:list");
        keys.add(UserRateLimitFilter.PREFIX + jwtUserId(tokenA) + ":address:list");
        keys.add(UserRateLimitFilter.PREFIX + jwtUserId(tokenB) + ":address:list");

        assertEquals(200, call(tokenA, device));
        assertEquals(200, call(tokenB, device));
        assertEquals(200, call(tokenA, device));
        assertEquals(429, call(tokenB, device));

        String other = "device-member-other99";
        keys.add(UserRateLimitFilter.DEVICE_PREFIX + other + ":address:list");
        assertEquals(200, call(tokenA, other));
    }

    private int call(String token, String device) throws Exception {
        var req = get("/app/address:list")
                .header("Authorization", "Bearer " + token)
                .header(UserRateLimitFilter.HEADER_DEVICE_ID, device);
        String body = mvc.perform(req).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("code").asInt();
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
        String payload = new String(java.util.Base64.getUrlDecoder().decode(seg), java.nio.charset.StandardCharsets.UTF_8);
        return objectMapper.readTree(payload).get("userId").asText();
    }
}
