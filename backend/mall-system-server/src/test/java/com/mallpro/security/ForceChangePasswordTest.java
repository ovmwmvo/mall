package com.mallpro.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mallpro.cmd.system.LoginCmd;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【默认口令强制修改 · M3 闭环验收】system-server 侧（开关打开）
 *
 * @TestPropertySource 打开 mall.password.force-change.enabled（生产默认关，见 application.yml）。
 * 测试账号 shopadmin / 123456，@BeforeEach 恢复种子口令、@AfterEach 恢复 + 清 Redis（防污染其它测试类）。
 *
 * 覆盖：
 *   1. 默认口令登录 → mustChangePassword=true；业务命令一律 403「请先修改默认口令」；
 *      whoami/登出白名单放行；auth.refresh 续期重判，签出的新令牌仍受限（堵刷新绕过）
 *   2. 改密成功 → 旧 token 401；用新口令登录拿到干净令牌，业务命令恢复 200
 *
 * 与 ChangePasswordTest 的区别：那边验证「改密撤销全部会话」，这边验证「没改密前寸步难行」。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "mall.password.force-change.enabled=true")
class ForceChangePasswordTest {

    private static final String OLD = "123456";
    private static final String NEW = "NewPass2026";

    @Autowired private MockMvc mvc;
    @Autowired private LoginCmd loginCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StringRedisTemplate redis;

    private JdbcTemplate jdbcTemplate;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private Long shopAdminId;
    private final List<String> jtis = new ArrayList<>();

    @Autowired
    void setSystemDataSource(@Qualifier("systemDs") DataSource systemDs) {
        this.jdbcTemplate = new JdbcTemplate(systemDs);
    }

    @BeforeEach
    void setUp() {
        shopAdminId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE username='shopadmin' AND tenant_id=1 AND deleted=0", Long.class);
        assertNotNull(shopAdminId, "测试依赖 shopadmin（tenant 1）");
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
    void defaultPasswordIsRestrictedAndRefreshCannotBypassGate() throws Exception {
        String[] p = login(OLD, true);

        // 闸门在统一入口、权限校验之前：绕过前端直接 curl 也调不通业务命令
        mvc.perform(get("/app/system:user:list").header("Authorization", "Bearer " + p[0]))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("请先修改默认口令"));

        // 白名单：whoami 与登出仍可用
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + p[0]))
                .andExpect(jsonPath("$.code").value(200));

        // 续期重判：后端从库里查到仍是 BCrypt(123456)，换出来的新 access 依旧带标记
        JsonNode refreshed = objectMapper.readTree(mvc.perform(post("/app/auth.refresh")
                        .param("refreshToken", p[1]))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.mustChangePassword").value(true))
                .andReturn().getResponse().getContentAsString()).get("data");
        String newAccess = refreshed.get("token").asText();
        String newRefresh = refreshed.get("refreshToken").asText();
        jtis.add(jwtUtil.parse(newAccess).getId());
        jtis.add(jwtUtil.parse(newRefresh).getId());
        mvc.perform(get("/app/system:user:list").header("Authorization", "Bearer " + newAccess))
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("请先修改默认口令"));
    }

    @Test
    void changingPasswordIssuesCleanToken() throws Exception {
        String[] p = login(OLD, true);
        mvc.perform(post("/app/auth.changePassword")
                        .header("Authorization", "Bearer " + p[0])
                        .param("oldPassword", OLD)
                        .param("newPassword", NEW))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.changed").value(true));

        // 后端 revokeAll：当前受限令牌立刻失效
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + p[0]))
                .andExpect(jsonPath("$.code").value(401));

        // 重新登录换干净令牌，登录态命令恢复可用。
        // 注意不用 system:user:list 判活：shopadmin 是商户管理员，本身没有这个权限码
        // （用例 1 里 403 且文案是「请先修改默认口令」，正说明闸门排在权限校验之前）。
        String[] clean = login(NEW, false);
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + clean[0]))
                .andExpect(jsonPath("$.code").value(200));
    }

    /** 登录并返回 [access, refresh]，顺带断言 mustChangePassword 与预期一致，登记 jti 供清理。 */
    private String[] login(String password, boolean mustChange) {
        Map<?, ?> result = (Map<?, ?>) loginCmd.doCmd(
                Map.of("username", "shopadmin", "password", password));
        String token = (String) result.get("token");
        String refresh = (String) result.get("refreshToken");
        assertTrue(Boolean.TRUE.equals(result.get("mustChangePassword")) == mustChange,
                "mustChangePassword 应为 " + mustChange + "，实际 " + result.get("mustChangePassword"));
        jtis.add(jwtUtil.parse(token).getId());
        jtis.add(jwtUtil.parse(refresh).getId());
        return new String[]{token, refresh};
    }
}
