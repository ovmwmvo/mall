package com.mallpro.cmd.member;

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
 * 【验证码发图 IP 频控验收】mall-server 侧（member.captcha）
 * 与后台 CaptchaRateLimitTest 同构：阈值调成 2 次/分钟，第 3 次 429，换 IP 正常。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.system-server.base-url=http://127.0.0.1:1",
        "mall.login.captcha-limit-per-minute=2"
})
class MemberCaptchaRateLimitTest {

    private static final String IP_A = "198.51.100.71";
    private static final String IP_B = "198.51.100.72";

    @Autowired private MockMvc mvc;
    @Autowired private StringRedisTemplate redis;

    @AfterEach
    void tearDown() {
        redis.delete("login:captchaRate:" + IP_A);
        redis.delete("login:captchaRate:" + IP_B);
    }

    @Test
    void memberCaptchaIssuanceIsRateLimitedPerIp() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/app/member.captcha").header("X-Forwarded-For", IP_A))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.image").isNotEmpty());
        }
        mvc.perform(post("/app/member.captcha").header("X-Forwarded-For", IP_A))
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.msg").value("操作过于频繁，请 1 分钟后再试"));

        mvc.perform(post("/app/member.captcha").header("X-Forwarded-For", IP_B))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.captchaId").isNotEmpty());
    }
}
