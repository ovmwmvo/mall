package com.mallpro.cmd.member;

import com.mallpro.common.BizException;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【C 端业主自助改密 · member.changePassword 验收】mall-server 侧
 *
 * 覆盖场景（每个用例现注册一个临时业主，@AfterEach 删库 + 清 Redis）：
 *   1. 原密码错 → 400「原密码不正确」，当前 token 仍可用
 *   2. 新密码太短 / 与原密码相同 → 400
 *   3. 改密成功 → 两台设备的 access 与 refresh 全部失效；旧口令登不上；新口令能登录；库里是 BCrypt
 *   4. 后台 admin token 调 member.changePassword → 403「请使用业主账号操作」
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "mall.system-server.base-url=http://127.0.0.1:1")
class MemberChangePasswordTest {

    private static final String USERNAME_PREFIX = "chgpwd-";
    private static final String OLD = "secret123";
    private static final String NEW = "NewPass2026";

    @Autowired private MockMvc mvc;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private MemberLoginCmd loginCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StringRedisTemplate redis;

    private String username;
    private Long memberId;
    private final List<String> jtis = new ArrayList<>();

    @BeforeEach
    void setUp() {
        username = USERNAME_PREFIX + System.currentTimeMillis();
        Map<?, ?> reg = (Map<?, ?>) registerCmd.doCmd(Map.of("username", username, "password", OLD,
                "tenantId", "1", "nickname", "改密测试"));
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
    void wrongOldPasswordRejectedAndSessionKept() throws Exception {
        String[] pair = login(OLD);
        mvc.perform(post("/app/member.changePassword")
                        .header("Authorization", "Bearer " + pair[0])
                        .param("oldPassword", "wrong-old")
                        .param("newPassword", NEW))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("原密码不正确"));

        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + pair[0]))
                .andExpect(jsonPath("$.code").value(200));
        assertNotNull(login(OLD)[0]);
    }

    @Test
    void newPasswordRuleChecks() throws Exception {
        String[] pair = login(OLD);
        mvc.perform(post("/app/member.changePassword")
                        .header("Authorization", "Bearer " + pair[0])
                        .param("oldPassword", OLD)
                        .param("newPassword", "123"))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("新密码长度需 6~50"));

        mvc.perform(post("/app/member.changePassword")
                        .header("Authorization", "Bearer " + pair[0])
                        .param("oldPassword", OLD)
                        .param("newPassword", OLD))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("新密码不能与原密码相同"));
    }

    @Test
    void changePasswordRevokesAllAccessAndRefreshAndOldPasswordFails() throws Exception {
        String[] p1 = login(OLD);
        String[] p2 = login(OLD);

        mvc.perform(post("/app/member.changePassword")
                        .header("Authorization", "Bearer " + p1[0])
                        .param("oldPassword", OLD)
                        .param("newPassword", NEW))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.changed").value(true));

        // 两台设备的 access 立刻失效
        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + p1[0]))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + p2[0]))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));

        // 两张 refresh 一并作废
        mvc.perform(post("/app/member.refresh").param("refreshToken", p1[1]))
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(post("/app/member.refresh").param("refreshToken", p2[1]))
                .andExpect(jsonPath("$.code").value(401));

        // 旧口令登不上（统一文案）
        BizException oldLogin = assertThrows(BizException.class,
                () -> loginCmd.doCmd(Map.of("username", username, "password", OLD, "tenantId", "1")));
        assertEquals("手机号或密码错误", oldLogin.getMessage());

        // 新口令可登录且可用
        String[] p3 = login(NEW);
        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + p3[0]))
                .andExpect(jsonPath("$.code").value(200));

        String hash = jdbcTemplate.queryForObject(
                "SELECT password FROM member_user WHERE id=?", String.class, memberId);
        assertNotEquals(NEW, hash);
        assertTrue(hash.startsWith("$2"), "应为 BCrypt 哈希，实际：" + hash);
        assertFalse(hash.contains(NEW), "哈希里不应出现明文");
    }

    @Test
    void adminTokenCannotCallMemberChangePassword() throws Exception {
        String adminToken = jwtUtil.generate(999L, 0L, "fakeadmin",
                List.of("goods:list"), List.of("super_admin"));
        jtis.add(jwtUtil.parse(adminToken).getId());

        mvc.perform(post("/app/member.changePassword")
                        .header("Authorization", "Bearer " + adminToken)
                        .param("oldPassword", OLD)
                        .param("newPassword", NEW))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("请使用业主账号操作"));
    }

    /** 登录一次，返回 [access, refresh]，登记 jti 供清理。 */
    private String[] login(String password) {
        Map<?, ?> result = (Map<?, ?>) loginCmd.doCmd(
                Map.of("username", username, "password", password, "tenantId", "1"));
        String token = (String) result.get("token");
        String refresh = (String) result.get("refreshToken");
        jtis.add(jwtUtil.parse(token).getId());
        jtis.add(jwtUtil.parse(refresh).getId());
        return new String[]{token, refresh};
    }
}
