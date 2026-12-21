package com.mallpro.security;

import com.mallpro.cmd.system.LoginCmd;
import com.mallpro.common.BizException;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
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
 * 【自助改密 · auth.changePassword 验收】system-server 侧
 *
 * 覆盖场景（测试账号 shopadmin / 原口令 123456，@AfterEach 恢复）：
 *   1. 原密码错 → 400「原密码不正确」，当前 token 仍可用、口令未变
 *   2. 新密码长度不合规 / 与原密码相同 → 400（分别在 validate 拦截）
 *   3. 改密成功 → 当前 access + 另一张 access + 全部 refresh 立刻失效；
 *      旧口令登不进去；新口令登录成功；库里是 BCrypt 密文
 *   4. member token 调 auth.changePassword → 403（三端隔离，不能拿业主 id 改 sys_user）
 */
@SpringBootTest
@AutoConfigureMockMvc
class ChangePasswordTest {

    private static final String OLD = "123456";
    private static final String NEW = "NewPass2026";

    @Autowired private MockMvc mvc;
    @Autowired private LoginCmd loginCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private StringRedisTemplate redis;

    private JdbcTemplate jdbcTemplate;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Autowired
    void setSystemDataSource(@Qualifier("systemDs") DataSource systemDs) {
        this.jdbcTemplate = new JdbcTemplate(systemDs);
    }

    private Long shopAdminId;
    private final List<String> jtis = new ArrayList<>();

    @BeforeEach
    void setUp() {
        shopAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username='shopadmin' AND tenant_id=1 AND deleted=0", Long.class);
        assertNotNull(shopAdminId, "测试依赖 shopadmin（tenant 1）");
        // 口令恢复成 123456、状态启用、清掉可能残留的撤销/失败计数
        jdbcTemplate.update("UPDATE sys_user SET status=1, password=? WHERE id=?", encoder.encode(OLD), shopAdminId);
        redis.delete("jwt:revokeBefore:admin:" + shopAdminId);
        redis.delete("jwt:refreshUser:admin:" + shopAdminId);
        redis.delete("login:fail:admin:shopadmin");
        redis.delete("login:lock:admin:shopadmin");
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("UPDATE sys_user SET status=1, password=? WHERE id=?", encoder.encode(OLD), shopAdminId);
        redis.delete("jwt:revokeBefore:admin:" + shopAdminId);
        redis.delete("jwt:refreshUser:admin:" + shopAdminId);
        redis.delete("login:fail:admin:shopadmin");
        redis.delete("login:lock:admin:shopadmin");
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
        mvc.perform(post("/app/auth.changePassword")
                        .header("Authorization", "Bearer " + pair[0])
                        .param("oldPassword", "not-my-password")
                        .param("newPassword", NEW))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("原密码不正确"));

        // 改密失败不踢人：当前 token 仍可用，旧口令仍能登录
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + pair[0]))
                .andExpect(jsonPath("$.code").value(200));
        assertNotNull(login(OLD)[0]);
    }

    @Test
    void newPasswordRuleChecks() throws Exception {
        String[] pair = login(OLD);
        mvc.perform(post("/app/auth.changePassword")
                        .header("Authorization", "Bearer " + pair[0])
                        .param("oldPassword", OLD)
                        .param("newPassword", "123"))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("新密码长度需 6~50"));

        mvc.perform(post("/app/auth.changePassword")
                        .header("Authorization", "Bearer " + pair[0])
                        .param("oldPassword", OLD)
                        .param("newPassword", OLD))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.msg").value("新密码不能与原密码相同"));
    }

    @Test
    void changePasswordRevokesAllAccessAndRefreshAndOldPasswordFails() throws Exception {
        String[] p1 = login(OLD);   // 设备 1
        String[] p2 = login(OLD);   // 设备 2
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + p1[0]))
                .andExpect(jsonPath("$.code").value(200));

        mvc.perform(post("/app/auth.changePassword")
                        .header("Authorization", "Bearer " + p1[0])
                        .param("oldPassword", OLD)
                        .param("newPassword", NEW))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.changed").value(true));

        // 当前 access 与另一台设备的 access 都立刻失效
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + p1[0]))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + p2[0]))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));

        // 两张 refresh 也一并作废：不能靠续期绕过改密
        mvc.perform(post("/app/auth.refresh").param("refreshToken", p1[1]))
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(post("/app/auth.refresh").param("refreshToken", p2[1]))
                .andExpect(jsonPath("$.code").value(401));

        // 旧口令登不进去（统一文案，不泄露原因）
        BizException oldLogin = assertThrows(BizException.class,
                () -> loginCmd.doCmd(Map.of("username", "shopadmin", "password", OLD)));
        assertEquals("用户名或密码错误", oldLogin.getMessage());

        // 新口令可登录，新 token 可用
        String[] p3 = login(NEW);
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + p3[0]))
                .andExpect(jsonPath("$.code").value(200));

        // 库里存的是 BCrypt 密文（不是明文，也不是原哈希）
        String hash = jdbcTemplate.queryForObject(
                "SELECT password FROM sys_user WHERE id=?", String.class, shopAdminId);
        assertNotEquals(NEW, hash);
        assertTrue(hash.startsWith("$2"), "应为 BCrypt 哈希，实际：" + hash);
        assertFalse(hash.contains(NEW), "哈希里不应出现明文");
    }

    @Test
    void memberTokenCannotChangeAdminPassword() throws Exception {
        String memberToken = jwtUtil.generateMember(1L, 1L, "some-member", "member");
        jtis.add(jwtUtil.parse(memberToken).getId());

        mvc.perform(post("/app/auth.changePassword")
                        .header("Authorization", "Bearer " + memberToken)
                        .param("oldPassword", OLD)
                        .param("newPassword", NEW))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("请使用业主端修改密码"));
    }

    /** 登录一次，返回 [access, refresh]，并登记 jti 供清理。 */
    private String[] login(String password) {
        Map<?, ?> result = (Map<?, ?>) loginCmd.doCmd(
                Map.of("username", "shopadmin", "password", password));
        String token = (String) result.get("token");
        String refresh = (String) result.get("refreshToken");
        jtis.add(jwtUtil.parse(token).getId());
        jtis.add(jwtUtil.parse(refresh).getId());
        return new String[]{token, refresh};
    }
}
