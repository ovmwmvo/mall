package com.mallpro.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【验证码发图 IP 频控验收】system-server 侧
 *
 * @TestPropertySource 把阈值调成 2 次/分钟（生产默认 60，见 application.yml）。
 * 覆盖：
 *   1. 同一 IP 前 2 次 auth.captcha 正常返回 SVG，第 3 次 429「操作过于频繁，请 1 分钟后再试」
 *   2. 换一个 IP 不受影响（计数按 IP 隔离）
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "mall.login.captcha-limit-per-minute=2")
class CaptchaRateLimitTest {

    private static final String IP_A = "198.51.100.61";
    private static final String IP_B = "198.51.100.62";

    @Autowired private MockMvc mvc;
    @Autowired private StringRedisTemplate redis;

    @AfterEach
    void tearDown() {
        redis.delete("login:captchaRate:" + IP_A);
        redis.delete("login:captchaRate:" + IP_B);
    }

    @Test
    void captchaIssuanceIsRateLimitedPerIp() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/app/auth.captcha").header("X-Forwarded-For", IP_A))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.image").isNotEmpty());
        }
        mvc.perform(post("/app/auth.captcha").header("X-Forwarded-For", IP_A))
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.msg").value("操作过于频繁，请 1 分钟后再试"));

        // 换 IP 照常
        mvc.perform(post("/app/auth.captcha").header("X-Forwarded-For", IP_B))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.captchaId").isNotEmpty());
    }
}
