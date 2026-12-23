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

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 【M2-③ 设备维度限流 · system 侧】
 *
 * 用户桶放宽到 100，设备桶收窄到 3：验证「同一设备轮换账号仍受设备桶约束」，
 * 换设备立即恢复；非法/缺失 X-Device-Id 退化成 ip-{ip}，不建畸形 key。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.ratelimit.user.capacity=100",
        "mall.ratelimit.user.refill-per-second=10",
        "mall.ratelimit.device.enabled=true",
        "mall.ratelimit.device.capacity=3",
        "mall.ratelimit.device.refill-per-second=0.001",
        "mall.ratelimit.device.bucket-ttl-seconds=600"
})
class DeviceRateLimitTest {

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
    void sameDeviceAcrossUsersHitsDeviceBucket() throws Exception {
        String admin = login("admin");
        String shop = login("shopadmin");
        String device = "device-e2e-abcdef1234";
        String key = UserRateLimitFilter.DEVICE_PREFIX + device + ":auth.whoami";
        keys.add(key);
        keys.add(UserRateLimitFilter.PREFIX + jwtUtil.parse(admin).get("userId") + ":auth.whoami");
        keys.add(UserRateLimitFilter.PREFIX + jwtUtil.parse(shop).get("userId") + ":auth.whoami");

        // 同设备换两个用户：用户桶都充足（100），设备桶 3 次耗尽
        assertEquals(200, call(admin, device));
        assertEquals(200, call(shop, device));
        assertEquals(200, call(admin, device));
        String body = mvc.perform(get("/app/auth.whoami")
                        .header("Authorization", "Bearer " + shop)
                        .header(UserRateLimitFilter.HEADER_DEVICE_ID, device))
                .andReturn().getResponse().getContentAsString();
        assertEquals(429, objectMapper.readTree(body).get("code").asInt());
        assertEquals("请求过于频繁，请稍后再试", objectMapper.readTree(body).get("msg").asText());

        Long ttl = redis.getExpire(key);
        assertTrue(ttl != null && ttl > 0 && ttl <= 600, "设备桶 TTL 异常：" + ttl);

        // 换一台设备 → 放行
        String other = "device-e2e-other99";
        keys.add(UserRateLimitFilter.DEVICE_PREFIX + other + ":auth.whoami");
        assertEquals(200, call(admin, other));
    }

    @Test
    void invalidOrMissingDeviceIdFallsBackToIp() throws Exception {
        String admin = login("admin");
        String ipKey = UserRateLimitFilter.DEVICE_PREFIX + "ip-127.0.0.1:auth.whoami";
        keys.add(ipKey);
        keys.add(UserRateLimitFilter.PREFIX + jwtUtil.parse(admin).get("userId") + ":auth.whoami");

        assertEquals(200, call(admin, "bad!id"));
        assertEquals(200, call(admin, null));
        assertEquals(200, call(admin, "bad!id"));
        assertEquals(429, call(admin, null));
        assertTrue(redis.getExpire(ipKey) != null, "应落到 ip 退化桶");
        Long badTtl = redis.getExpire(UserRateLimitFilter.DEVICE_PREFIX + "bad!id:auth.whoami");
        assertTrue(badTtl == null || badTtl < 0, "非法设备头不应建畸形桶");
    }

    private int call(String token, String device) throws Exception {
        var req = get("/app/auth.whoami").header("Authorization", "Bearer " + token);
        if (device != null) req.header(UserRateLimitFilter.HEADER_DEVICE_ID, device);
        String body = mvc.perform(req).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("code").asInt();
    }

    private String login(String username) throws Exception {
        MvcResult r = mvc.perform(post("/app/auth.login")
                        .param("username", username).param("password", "123456"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value(200))
                .andReturn();
        return objectMapper.readTree(r.getResponse().getContentAsString()).get("data").get("token").asText();
    }
}
