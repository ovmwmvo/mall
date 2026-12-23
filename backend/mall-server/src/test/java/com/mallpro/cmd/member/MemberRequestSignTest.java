package com.mallpro.cmd.member;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mallpro.security.RequestSignFilter;
import com.mallpro.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【M2-① 请求签名 + nonce 防重放 · 业主端 mall-server 侧】与 RequestSignTest 同构。
 * 每个用例现注册一个临时业主，@AfterEach 删库 + 清 Redis nonce。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.sign.enabled=true",
        "mall.system-server.base-url=http://127.0.0.1:1"
})
class MemberRequestSignTest {

    @Autowired private MockMvc mvc;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StringRedisTemplate redis;

    private String username;
    private final List<String> nonces = new ArrayList<>();

    @BeforeEach
    void setUp() {
        username = "signtest-" + System.currentTimeMillis();
        registerCmd.doCmd(Map.of("username", username, "password", "secret123",
                "tenantId", "1", "nickname", "签名测试"));
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM member_user WHERE username = ?", username);
        for (String n : nonces) redis.delete(RequestSignFilter.NONCE_PREFIX + n);
        UserContext.clear();
        com.mallpro.tenant.TenantContext.clear();
    }

    @Test
    void signedRequestPassesAndReplayRejected() throws Exception {
        String token = login();
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = nextNonce();
        String sig = sign(token, "GET", "/app/address:list", "", ts, nonce);
        java.util.concurrent.Callable<String> perform = () -> {
            try {
                return mvc.perform(get("/app/address:list")
                                .header("Authorization", "Bearer " + token)
                                .header(RequestSignFilter.HEADER_SIGN, sig)
                                .header(RequestSignFilter.HEADER_TIMESTAMP, ts)
                                .header(RequestSignFilter.HEADER_NONCE, nonce))
                        .andReturn().getResponse().getContentAsString();
            } catch (Exception e) { throw new RuntimeException(e); }
        };
        assertEquals(200, objectMapper.readTree(perform.call()).get("code").asInt());
        assertEquals(401, objectMapper.readTree(perform.call()).get("code").asInt());   // 同一 nonce 重放

        // 缺签名头 → 401 固定文案
        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("请求签名校验失败"));

        // 免签命令 member.captcha 不带签名头 → 200
        mvc.perform(post("/app/member.captcha")).andExpect(jsonPath("$.code").value(200));
    }

    private String login() throws Exception {
        MvcResult r = mvc.perform(post("/app/member.login")
                        .param("username", username).param("password", "secret123").param("tenantId", "1"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode data = objectMapper.readTree(r.getResponse().getContentAsString()).get("data");
        return data.get("token").asText();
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
