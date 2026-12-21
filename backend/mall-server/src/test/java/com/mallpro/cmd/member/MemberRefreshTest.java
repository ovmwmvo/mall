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

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【双 token · member.refresh 验收】mall-server 侧
 *
 * 覆盖场景：
 *   1. 业主登录返回 token + refreshToken；member.refresh 换新的一对，新 access 能调白名单命令；
 *      旧 refresh 复用 → 401 复用文案，并且整族撤销（轮换出的新 refresh / 新 access 立刻失效）
 *   2. 后台 refresh（userType 非 member）不能走 member.refresh；业主 refresh 不能当 access 用
 *   3. member.logout 带 refreshToken → refresh 立刻失效（普通失效文案）
 *   4. 直接 SQL 禁用业主 → refresh 401 账号已停用
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "mall.system-server.base-url=http://127.0.0.1:1")
class MemberRefreshTest {

    /** 与 MemberRefreshCmd.REUSE_MSG 一致 */
    private static final String REUSE_MSG = "检测到刷新令牌被重复使用，已撤销全部登录会话，请重新登录";

    private static final String USERNAME = "refresh-" + System.currentTimeMillis();

    @Autowired private MockMvc mvc;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private MemberLoginCmd loginCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StringRedisTemplate redis;
    @Autowired private ObjectMapper objectMapper;

    private Long memberId;
    private final List<String> jtis = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Map<?, ?> reg = (Map<?, ?>) registerCmd.doCmd(Map.of("username", USERNAME, "password", "secret123",
                "tenantId", "1", "nickname", "刷新测试"));
        memberId = ((Number) reg.get("id")).longValue();
        assertNotNull(memberId);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM member_user WHERE username = ?", USERNAME);
        for (String jti : jtis) {
            String family = redis.opsForValue().get("jwt:refreshUsed:" + jti);
            if (family != null && !"legacy".equals(family)) redis.delete("jwt:refreshFamily:" + family);
            redis.delete("jwt:blacklist:" + jti);
            redis.delete("jwt:refresh:" + jti);
            redis.delete("jwt:refreshUsed:" + jti);
        }
        redis.delete("jwt:refreshUser:member:" + memberId);
        redis.delete("jwt:revokeBefore:member:" + memberId);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void memberRefreshRotatesAndReplayRevokesFamily() throws Exception {
        Map<?, ?> login = doLogin();
        String access = track((String) login.get("token"));
        String refresh = track((String) login.get("refreshToken"));
        assertNotNull(refresh);

        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + access))
                .andExpect(jsonPath("$.code").value(200));

        String body = mvc.perform(post("/app/member.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(body).get("data");
        String newAccess = track(data.get("token").asText());
        String newRefresh = track(data.get("refreshToken").asText());
        assertNotEquals(access, newAccess);
        assertNotEquals(refresh, newRefresh);
        // 新 access 仍是业主身份（userType=member，带在白名单命令能过）
        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + newAccess))
                .andExpect(jsonPath("$.code").value(200));

        // 【复用检测】旧 refresh 再次出现 → 401 复用文案
        mvc.perform(post("/app/member.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value(REUSE_MSG));

        // 整族撤销：轮换出来的新 refresh 失效；revokeAll 让新 access 也立刻失效
        mvc.perform(post("/app/member.refresh").param("refreshToken", newRefresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + newAccess))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));

        // 重新登录后恢复正常
        Map<?, ?> fresh = doLogin();
        String freshRefresh = track((String) fresh.get("refreshToken"));
        mvc.perform(post("/app/member.refresh").param("refreshToken", freshRefresh))
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void ownerRefreshCannotBeUsedAsAccessToken() throws Exception {
        Map<?, ?> login = doLogin();
        String refresh = track((String) login.get("refreshToken"));

        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + refresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
    }

    @Test
    void adminRefreshTokenRejectedOnMemberEndpoint() throws Exception {
        // 后台 refresh（无 userType claim）不能拿来 member.refresh 换业主 access
        String adminRefresh = jwtUtil.generateRefresh(memberId, 1L, "someone", null);
        track(adminRefresh);
        mvc.perform(post("/app/member.refresh").param("refreshToken", adminRefresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("刷新令牌无效，请重新登录"));
    }

    @Test
    void logoutWithRefreshTokenKillsRefresh() throws Exception {
        Map<?, ?> login = doLogin();
        String access = track((String) login.get("token"));
        String refresh = track((String) login.get("refreshToken"));

        mvc.perform(post("/app/member.logout").header("Authorization", "Bearer " + access)
                        .param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(200));

        // 登出是主动撤销，不是复用：普通失效文案
        mvc.perform(post("/app/member.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
    }

    @Test
    void sqlDisabledMemberCannotRefresh() throws Exception {
        Map<?, ?> login = doLogin();
        String refresh = track((String) login.get("refreshToken"));

        jdbcTemplate.update("UPDATE member_user SET status=0 WHERE id=?", memberId);

        mvc.perform(post("/app/member.refresh").param("refreshToken", refresh))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("账号已停用，请联系管理员"));
    }

    // ---------- 工具 ----------

    private Map<?, ?> doLogin() {
        return (Map<?, ?>) loginCmd.doCmd(
                Map.of("username", USERNAME, "password", "secret123", "tenantId", "1"));
    }

    private String track(String token) {
        jtis.add(jwtUtil.parse(token).getId());
        return token;
    }
}
