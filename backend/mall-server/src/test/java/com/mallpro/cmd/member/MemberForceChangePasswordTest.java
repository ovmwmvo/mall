package com.mallpro.cmd.member;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mallpro.security.JwtUtil;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【业主端默认口令强制修改 · M3 闭环验收】mall-server 侧（开关打开）
 *
 * 与 ForceChangePasswordTest（system-server）同构，验证三端同构的闸门确实落在两个进程：
 *   1. 用 123456 注册的业主登录后受限 → address:list 403「请先修改默认口令」
 *   2. member.refresh 续期重判，新令牌仍受限（堵刷新绕过）
 *   3. member.changePassword 改密后，新口令登录拿到干净令牌，业务恢复 200
 * 每个用例现注册一个临时业主（口令故意用 123456 命中默认口令），@AfterEach 删库 + 清 Redis。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.password.force-change.enabled=true",
        "mall.system-server.base-url=http://127.0.0.1:1"
})
class MemberForceChangePasswordTest {

    private static final String USERNAME_PREFIX = "forcepwd-";
    private static final String OLD = "123456";
    private static final String NEW = "NewPass2026";

    @Autowired private MockMvc mvc;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private MemberLoginCmd loginCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StringRedisTemplate redis;
    @Autowired private ObjectMapper objectMapper;

    private String username;
    private Long memberId;
    private final List<String> jtis = new ArrayList<>();

    @BeforeEach
    void setUp() {
        username = USERNAME_PREFIX + System.currentTimeMillis();
        Map<?, ?> reg = (Map<?, ?>) registerCmd.doCmd(Map.of("username", username, "password", OLD,
                "tenantId", "1", "nickname", "强制改密测试"));
        memberId = ((Number) reg.get("id")).longValue();
        assertNotNull(memberId);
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
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void defaultPasswordIsRestrictedAndRefreshCannotBypassGate() throws Exception {
        String[] p = login(OLD, true);
        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + p[0]))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("请先修改默认口令"));

        // 续期重判：后端从 member_user 查到仍是 BCrypt(123456)，新令牌依旧带标记
        JsonNode refreshed = objectMapper.readTree(mvc.perform(post("/app/member.refresh")
                        .param("refreshToken", p[1]))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.mustChangePassword").value(true))
                .andReturn().getResponse().getContentAsString()).get("data");
        String newAccess = refreshed.get("token").asText();
        String newRefresh = refreshed.get("refreshToken").asText();
        jtis.add(jwtUtil.parse(newAccess).getId());
        jtis.add(jwtUtil.parse(newRefresh).getId());
        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + newAccess))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("请先修改默认口令"));
    }

    @Test
    void changingPasswordIssuesCleanToken() throws Exception {
        String[] p = login(OLD, true);
        mvc.perform(post("/app/member.changePassword")
                        .header("Authorization", "Bearer " + p[0])
                        .param("oldPassword", OLD)
                        .param("newPassword", NEW))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.changed").value(true));

        String[] clean = login(NEW, false);
        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + clean[0]))
                .andExpect(jsonPath("$.code").value(200));
    }

    /** 登录并返回 [access, refresh]，断言 mustChangePassword，登记 jti 供清理。 */
    private String[] login(String password, boolean mustChange) {
        Map<?, ?> result = (Map<?, ?>) loginCmd.doCmd(
                Map.of("username", username, "password", password, "tenantId", "1"));
        String token = (String) result.get("token");
        String refresh = (String) result.get("refreshToken");
        assertTrue(Boolean.TRUE.equals(result.get("mustChangePassword")) == mustChange,
                "mustChangePassword 应为 " + mustChange + "，实际 " + result.get("mustChangePassword"));
        jtis.add(jwtUtil.parse(token).getId());
        jtis.add(jwtUtil.parse(refresh).getId());
        return new String[]{token, refresh};
    }
}
