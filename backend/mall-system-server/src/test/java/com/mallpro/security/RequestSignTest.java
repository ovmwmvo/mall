package com.mallpro.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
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

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【M2-① 请求签名 + nonce 防重放 · system-server 侧】
 *
 * @TestPropertySource 打开 mall.sign.enabled=true（生产默认关，用 MALL_SIGN_ENABLED=true 打开）。
 * 覆盖：正常签名、缺头、时间戳超窗、篡改参数、nonce 重放、POST 表单参数参与签名、免签命令。
 * 规范串与前端 request.js 逐字一致：METHOD\nURI\nsortedParams\nts\nnonce，HMAC key = access token 原文。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "mall.sign.enabled=true")
class RequestSignTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StringRedisTemplate redis;

    private final List<String> nonces = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (String n : nonces) redis.delete(RequestSignFilter.NONCE_PREFIX + n);
        com.mallpro.security.UserContext.clear();
        com.mallpro.tenant.TenantContext.clear();
    }

    @Test
    void signedGetPassesAndMissingHeadersRejected() throws Exception {
        String token = login();
        String nonce = nextNonce();
        String ts = String.valueOf(System.currentTimeMillis());
        String sig = sign(token, "GET", "/app/auth.whoami", "", ts, nonce);

        mvc.perform(get("/app/auth.whoami")
                        .header("Authorization", "Bearer " + token)
                        .header(RequestSignFilter.HEADER_SIGN, sig)
                        .header(RequestSignFilter.HEADER_TIMESTAMP, ts)
                        .header(RequestSignFilter.HEADER_NONCE, nonce))
                .andExpect(jsonPath("$.code").value(200));

        // 缺签名头 → 401 固定文案
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("请求签名校验失败"));
    }

    @Test
    void staleTimestampAndTamperedParamsRejected() throws Exception {
        String token = login();
        String ts = String.valueOf(System.currentTimeMillis() - 10 * 60 * 1000L);   // 超 ±5min
        String nonce = nextNonce();
        String sig = sign(token, "GET", "/app/auth.whoami", "", ts, nonce);
        mvc.perform(get("/app/auth.whoami")
                        .header("Authorization", "Bearer " + token)
                        .header(RequestSignFilter.HEADER_SIGN, sig)
                        .header(RequestSignFilter.HEADER_TIMESTAMP, ts)
                        .header(RequestSignFilter.HEADER_NONCE, nonce))
                .andExpect(jsonPath("$.code").value(401));

        // 签名后改参数 → 401（以 goods:list 的 name 参数为例，签名用空 params）
        String ts2 = String.valueOf(System.currentTimeMillis());
        String nonce2 = nextNonce();
        String sig2 = sign(token, "GET", "/app/goods:list", "", ts2, nonce2);
        mvc.perform(get("/app/goods:list").param("name", "篡改")
                        .header("Authorization", "Bearer " + token)
                        .header(RequestSignFilter.HEADER_SIGN, sig2)
                        .header(RequestSignFilter.HEADER_TIMESTAMP, ts2)
                        .header(RequestSignFilter.HEADER_NONCE, nonce2))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void nonceReplayRejected() throws Exception {
        String token = login();
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = nextNonce();
        String sig = sign(token, "GET", "/app/auth.whoami", "", ts, nonce);
        java.util.concurrent.Callable<String> req = () -> {
            try {
                return mvc.perform(get("/app/auth.whoami")
                                .header("Authorization", "Bearer " + token)
                                .header(RequestSignFilter.HEADER_SIGN, sig)
                                .header(RequestSignFilter.HEADER_TIMESTAMP, ts)
                                .header(RequestSignFilter.HEADER_NONCE, nonce))
                        .andReturn().getResponse().getContentAsString();
            } catch (Exception e) { throw new RuntimeException(e); }
        };
        assertNotNull(objectMapper.readTree(req.call()).get("data"));
        JsonNode second = objectMapper.readTree(req.call());
        org.junit.jupiter.api.Assertions.assertEquals(401, second.get("code").asInt());
    }

    @Test
    void postFormParamsAreSignedAndExemptCodesWork() throws Exception {
        String token = login();
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = nextNonce();
        // POST 表单参数按 key 升序参与规范串（用 auth.whoami 的 POST 映射，不改库）
        String sig = sign(token, "POST", "/app/auth.whoami", "foo=bar", ts, nonce);
        mvc.perform(post("/app/auth.whoami").param("foo", "bar")
                        .header("Authorization", "Bearer " + token)
                        .header(RequestSignFilter.HEADER_SIGN, sig)
                        .header(RequestSignFilter.HEADER_TIMESTAMP, ts)
                        .header(RequestSignFilter.HEADER_NONCE, nonce))
                .andExpect(jsonPath("$.code").value(200));

        // 免签命令 auth.captcha 不带任何签名头 → 200
        mvc.perform(post("/app/auth.captcha"))
                .andExpect(jsonPath("$.code").value(200));
    }

    private String login() throws Exception {
        MvcResult r = mvc.perform(post("/app/auth.login")
                        .param("username", "shopadmin").param("password", "123456"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return objectMapper.readTree(r.getResponse().getContentAsString()).get("data").get("token").asText();
    }

    private String nextNonce() {
        String n = UUID.randomUUID().toString().replace("-", "");
        nonces.add(n);
        return n;
    }

    private String sign(String token, String method, String uri, String params, String ts, String nonce)
            throws Exception {
        String canonical = method + "\n" + uri + "\n" + params + "\n" + ts + "\n" + nonce;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] bytes = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }
}
