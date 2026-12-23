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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
 * 覆盖场景：
 *   1. 登录返回 token + refreshToken；refresh 换到新的一对，新 access 可用；
 *      无重放的连续轮换链 R1→R2→R3 一直可用
 *   2. 【reuse-detection】旧 refresh 复用 → 401 复用文案，并且整族撤销：
 *      轮换出来的新 refresh、新 access 立刻失效
 *   3. 【reuse-detection · 保守策略】复用命中 revokeAll：该用户其它设备的会话也一起下线
 *   4. refresh 令牌不能当 access 用（Authorization: Bearer <refresh> → 401）
 *   5. access 令牌不能当 refresh 用（typ 校验 → 401 刷新令牌无效）
 *   6. 登出带 refreshToken → 该 refresh 立刻失效（普通失效 401，不是复用）
 *   7. 命令禁用用户（revokeAll）→ refresh 一并失效，必须重新登录
 */
@SpringBootTest
@AutoConfigureMockMvc
class RefreshTokenTest {

    /** 与 RefreshCmd.REUSE_MSG 一致 */
    private static final String REUSE_MSG = "检测到刷新令牌被重复使用，已撤销全部登录会话，请重新登录";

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
            // 先清族集合（used 留痕里存着 familyId），再清普通键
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
    void refreshRotatesAndOldRefreshReplayRevokesFamily() throws Exception {
        Map<?, ?> login = doLogin();
        String access = track((String) login.get("token"));
        String refresh = track((String) login.get("refreshToken"));
        assertNotNull(refresh);

        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + access))
                .andExpect(jsonPath("$.code").value(200));

        // 换新的一对
        JsonNode data = doRefresh(refresh);
        String newAccess = track(data.get("token").asText());
        String newRefresh = track(data.get("refreshToken").asText());
        assertNotEquals(access, newAccess);
        assertNotEquals(refresh, newRefresh);

        // 新 access 可用
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + newAccess))
                .andExpect(jsonPath("$.code").value(200));

        // 【复用检测】旧 refresh（已被消费过）再次出现 → 401 复用文案
        mvc.perform(post("/app/auth.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value(REUSE_MSG));

        // 整族撤销：轮换出来的新 refresh 也失效（攻击者若已拿到新票，照样作废）
        mvc.perform(post("/app/auth.refresh").param("refreshToken", newRefresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));

        // revokeAll 连带旧 access：revokeBefore 让当前 access 也立刻不可用
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + newAccess))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
    }

    @Test
    void reuseDetectionRevokesOtherSessionsOfSameUser() throws Exception {
        // 同一用户两次登录 = 两个独立令牌族（两台设备）
        Map<?, ?> loginA = doLogin();
        String refreshA1 = track((String) loginA.get("refreshToken"));
        Map<?, ?> loginB = doLogin();
        String accessB = track((String) loginB.get("token"));
        String refreshB = track((String) loginB.get("refreshToken"));

        // 设备 A 正常轮换一次
        JsonNode rotatedA = doRefresh(refreshA1);
        String refreshA2 = track(rotatedA.get("refreshToken").asText());

        // 旧票 A1 被重放 → 复用检测：整族 + 该用户全部会话下线（保守策略）
        mvc.perform(post("/app/auth.refresh").param("refreshToken", refreshA1))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value(REUSE_MSG));

        mvc.perform(post("/app/auth.refresh").param("refreshToken", refreshA2))
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(post("/app/auth.refresh").param("refreshToken", refreshB))
                .andExpect(jsonPath("$.code").value(401));
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + accessB))
                .andExpect(jsonPath("$.code").value(401));

        // 重新登录后恢复正常（revokeBefore 只撤销此前签发的 token）
        Map<?, ?> fresh = doLogin();
        String freshAccess = track((String) fresh.get("token"));
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + freshAccess))
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void consecutiveRotationsWithoutReplayKeepWorking() throws Exception {
        Map<?, ?> login = doLogin();
        String r1 = track((String) login.get("refreshToken"));

        JsonNode d1 = doRefresh(r1);
        String a2 = track(d1.get("token").asText());
        String r2 = track(d1.get("refreshToken").asText());

        JsonNode d2 = doRefresh(r2);
        String a3 = track(d2.get("token").asText());
        String r3 = track(d2.get("refreshToken").asText());

        assertNotEquals(r2, r3);
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + a3))
                .andExpect(jsonPath("$.code").value(200));
        // 旧 access 依然能用（30 分钟内，未被撤销）
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + a2))
                .andExpect(jsonPath("$.code").value(200));
        // R3 还能继续轮换
        doRefresh(r3);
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

        // 登出是「主动撤销」不是「复用」：普通失效文案，不触发复用检测
        mvc.perform(post("/app/auth.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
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

        asPlatformAdmin();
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

    private JsonNode doRefresh(String refresh) throws Exception {
        String body = mvc.perform(post("/app/auth.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("data");
    }

    /** 记下 jti 以便 tearDown 清 Redis（access 的 jti 也要清黑名单） */
    private String track(String token) {
        jtis.add(jwtUtil.parse(token).getId());
        return token;
    }

    /** A01 归属校验后，直调 Cmd 需带平台身份（MockMvc 请求会清掉 ThreadLocal 上下文）。 */
    private void asPlatformAdmin() {
        com.mallpro.security.LoginUser u = new com.mallpro.security.LoginUser();
        u.setUserId(1L);
        u.setTenantId(0L);
        u.setUsername("admin");
        u.setRoles(java.util.List.of("super_admin"));
        com.mallpro.security.UserContext.set(u);
        TenantContext.set(0L);
    }
}
