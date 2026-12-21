package com.mallpro.cmd.member;

import com.mallpro.security.JwtUtil;
import com.mallpro.security.UserContext;
import com.mallpro.service.TokenGuardService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【token 撤销 / 登出失效 验收】mall-server 侧
 *
 * 覆盖三个场景：
 *   1. member.logout → 当前业主 token 立刻 401
 *   2. 直接 SQL 禁用 member_user → 旧 token 下一次请求立刻 401（每请求查库）
 *   3. admin token 打到业务域：revokeBefore（Redis）能立刻拦截；
 *      「回源 system-server 查状态」用不可达地址模拟故障 → 验证 fail-open 不误杀
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "mall.system-server.base-url=http://127.0.0.1:1")
class MemberLogoutTest {

    private static final String USERNAME = "logout-" + System.currentTimeMillis();

    @Autowired private MockMvc mvc;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private MemberLoginCmd loginCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private TokenGuardService tokenGuard;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private StringRedisTemplate redis;

    private Long memberId;
    private final List<String> jtis = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Map<?, ?> reg = (Map<?, ?>) registerCmd.doCmd(Map.of("username", USERNAME, "password", "secret123",
                "tenantId", "1", "nickname", "登出测试"));
        memberId = ((Number) reg.get("id")).longValue();
        assertNotNull(memberId);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM member_user WHERE username = ?", USERNAME);
        for (String jti : jtis) redis.delete("jwt:blacklist:" + jti);
        redis.delete("jwt:revokeBefore:admin:999");
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void memberLogoutRevokesCurrentToken() throws Exception {
        String token = loginToken();

        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200));

        mvc.perform(post("/app/member.logout").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.logout").value(true));

        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
    }

    @Test
    void sqlDisabledMemberIsRejectedOnNextRequest() throws Exception {
        String token = loginToken();

        jdbcTemplate.update("UPDATE member_user SET status=0 WHERE id=?", memberId);

        mvc.perform(get("/app/address:list").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("账号已停用，请联系管理员"));
    }

    @Test
    void adminTokenRevokedInBusinessDomainByRedis() throws Exception {
        // 模拟 admin token（无 userType）打业务域。回源地址指向不可达端口 → fail-open，
        // 但 revokeBefore 是纯 Redis 检查，仍然必须生效。
        String adminToken = jwtUtil.generate(999L, 0L, "fakeadmin",
                List.of("goods:list"), List.of("super_admin"));
        jtis.add(jwtUtil.parse(adminToken).getId());

        mvc.perform(get("/app/goods:list?pageNum=1&pageSize=1").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(200));

        tokenGuard.revokeAll("admin", 999L);

        mvc.perform(get("/app/goods:list?pageNum=1&pageSize=1").header("Authorization", "Bearer " + adminToken))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
    }

    private String loginToken() {
        Map<?, ?> result = (Map<?, ?>) loginCmd.doCmd(
                Map.of("username", USERNAME, "password", "secret123", "tenantId", "1"));
        String token = (String) result.get("token");
        jtis.add(jwtUtil.parse(token).getId());
        return token;
    }
}
