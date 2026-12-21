package com.mallpro.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mallpro.cmd.system.LoginCmd;
import com.mallpro.cmd.system.UserSaveCmd;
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
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【双 token · auth.refresh 验收】system-server 侧
 *
 * 覆盖五个场景：
 *   1. 登录返回 token + refreshToken；refresh 换到新的一对，新 access 可用；
 *      旧 refresh 复用立刻 401（一次性轮换）
 *   2. refresh 令牌不能当 access 用（Authorization: Bearer <refresh> → 401）
 *   3. access 令牌不能当 refresh 用（typ 校验 → 401 刷新令牌无效）
 *   4. 登出带 refreshToken → 该 refresh 立刻失效
 *   5. 命令禁用用户（revokeAll）→ refresh 一并失效，必须重新登录
 */
@SpringBootTest
@AutoConfigureMockMvc
class RefreshTokenTest {

    @Autowired private MockMvc mvc;
    @Autowired private LoginCmd loginCmd;
    @Autowired private UserSaveCmd userSaveCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private StringRedisTemplate redis;
    @Autowired private ObjectMapper objectMapper;

    private JdbcTemplate jdbcTemplate;

    @Autowired
    void setSystemDataSource(@Qualifier("systemDs") DataSource systemDs) {
        this.jdbcTemplate = new JdbcTemplate(systemDs);
    }

    private Long shopAdminId;
    private final List<String> jtis = new ArrayList<>();   // access 黑名单 / refresh 键，统一清理

    @BeforeEach
    void setUp() {
        shopAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username='shopadmin' AND tenant_id=1 AND deleted=0", Long.class);
        assertNotNull(shopAdminId, "测试依赖 shopadmin（tenant 1）");
        jdbcTemplate.update("UPDATE sys_user SET status=1 WHERE id=?", shopAdminId);
        redis.delete("jwt:revokeBefore:admin:" + shopAdminId);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("UPDATE sys_user SET status=1 WHERE id=?", shopAdminId);
        redis.delete("jwt:revokeBefore:admin:" + shopAdminId);
        for (String jti : jtis) {
            redis.delete("jwt:blacklist:" + jti);
            redis.delete("jwt:refresh:" + jti);
        }
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void refreshRotatesTokenAndRejectsReuse() throws Exception {
        Map<?, ?> login = doLogin();
        String access = track((String) login.get("token"));
        String refresh = track((String) login.get("refreshToken"));
        assertNotNull(refresh);

        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + access))
                .andExpect(jsonPath("$.code").value(200));

        // 换新的一对
        String body = mvc.perform(post("/app/auth.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(body).get("data");
        String newAccess = track(data.get("token").asText());
        String newRefresh = track(data.get("refreshToken").asText());
        assertNotEquals(access, newAccess);
        assertNotEquals(refresh, newRefresh);

        // 新 access 可用
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + newAccess))
                .andExpect(jsonPath("$.code").value(200));

        // 旧 refresh 已作废（一次性）：复用立刻 401
        mvc.perform(post("/app/auth.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));

        // 新 refresh 仍可用（轮换后的那张没问题）
        mvc.perform(post("/app/auth.refresh").param("refreshToken", newRefresh))
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void refreshTokenCannotBeUsedAsAccessToken() throws Exception {
        Map<?, ?> login = doLogin();
        String refresh = track((String) login.get("refreshToken"));

        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + refresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
    }

    @Test
    void accessTokenCannotBeUsedAsRefreshToken() throws Exception {
        Map<?, ?> login = doLogin();
        String access = track((String) login.get("token"));

        mvc.perform(post("/app/auth.refresh").param("refreshToken", access))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("刷新令牌无效，请重新登录"));
    }

    @Test
    void logoutWithRefreshTokenKillsRefresh() throws Exception {
        Map<?, ?> login = doLogin();
        String access = track((String) login.get("token"));
        String refresh = track((String) login.get("refreshToken"));

        mvc.perform(post("/app/auth.logout").header("Authorization", "Bearer " + access)
                        .param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(200));

        mvc.perform(post("/app/auth.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void logoutWithoutRefreshTokenFallsBackToRevokeAllRefresh() throws Exception {
        Map<?, ?> login = doLogin();
        String access = track((String) login.get("token"));
        String refresh = track((String) login.get("refreshToken"));

        // 老客户端不传 refreshToken：兜底撤销该用户全部 refresh
        mvc.perform(post("/app/auth.logout").header("Authorization", "Bearer " + access))
                .andExpect(jsonPath("$.code").value(200));

        mvc.perform(post("/app/auth.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void disableUserRevokesRefreshToo() throws Exception {
        Map<?, ?> login = doLogin();
        String refresh = track((String) login.get("refreshToken"));

        userSaveCmd.doCmd(Map.of("id", String.valueOf(shopAdminId), "username", "shopadmin", "status", "0"));
        userSaveCmd.doCmd(Map.of("id", String.valueOf(shopAdminId), "username", "shopadmin", "status", "1"));

        mvc.perform(post("/app/auth.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
    }

    // ---------- 工具 ----------

    private Map<?, ?> doLogin() {
        return (Map<?, ?>) loginCmd.doCmd(Map.of("username", "shopadmin", "password", "123456"));
    }

    /** 记下 jti 以便 tearDown 清 Redis（access 的 jti 也要清黑名单） */
    private String track(String token) {
        jtis.add(jwtUtil.parse(token).getId());
        return token;
    }
}
