package com.mallpro.security;

import com.mallpro.cmd.system.LoginCmd;
import com.mallpro.cmd.system.UserResetPwdCmd;
import com.mallpro.cmd.system.UserSaveCmd;
import com.mallpro.service.UserStateGuard;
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

import javax.sql.DataSource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【token 撤销 / 登出失效 验收】system-server 侧
 *
 * 覆盖四个场景：
 *   1. 登出（auth.logout）→ 当前 token 立刻 401，另一张不受影响
 *   2. 直接 SQL 禁用 sys_user → 旧 token 下一次请求立刻 401（每请求查库）
 *   3. 通过命令禁用（system:user:save status=0）→ 写 revokeBefore，即使重新启用旧 token 也不复活；
 *      重新登录的新 token 立刻可用（毫秒比较，不被同秒误伤）
 *   4. 重置密码（system:user:resetPwd）→ 旧 token 立刻 401
 */
@SpringBootTest
@AutoConfigureMockMvc
class TokenRevocationTest {

    @Autowired private MockMvc mvc;
    @Autowired private LoginCmd loginCmd;
    @Autowired private UserSaveCmd userSaveCmd;
    @Autowired private UserResetPwdCmd userResetPwdCmd;
    @Autowired private JwtUtil jwtUtil;
    /**
     * 注意：不能直接 @Autowired JdbcTemplate。
     * 本进程有两个 DataSource，但只显式声明了 sharedJdbcTemplate 一个 JdbcTemplate Bean，
     * Boot 的 JdbcTemplateAutoConfiguration 因此退避，@Autowired 拿到的实际是 sharedJdbcTemplate
     * （mall_pro_learn 里的遗留 sys_user 副本，id 恰好也是 2）——
     * 写 status=0 写进了副本库，mapper 读的 mall_system_learn 始终是 1。
     * 所以这里显式绑定 @Primary 的 systemDs。
     */
    private JdbcTemplate jdbcTemplate;

    @Autowired
    void setSystemDataSource(@Qualifier("systemDs") DataSource systemDs) {
        this.jdbcTemplate = new JdbcTemplate(systemDs);
    }
    @Autowired private StringRedisTemplate redis;
    @Autowired private UserStateGuard userStateGuard;

    private Long shopAdminId;
    private final List<String> jtis = new ArrayList<>();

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
        for (String jti : jtis) redis.delete("jwt:blacklist:" + jti);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void logoutRevokesOnlyCurrentToken() throws Exception {
        String token1 = loginToken();
        String token2 = loginToken();

        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token1))
                .andExpect(jsonPath("$.code").value(200));

        mvc.perform(post("/app/auth.logout").header("Authorization", "Bearer " + token1))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.logout").value(true));

        // 被登出的这张立刻失效
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token1))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));

        // 同一用户的另一张 token 不受影响（黑名单按 jti 精确撤销）
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token2))
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void sqlDisabledUserIsRejectedOnNextRequest() throws Exception {
        String token = loginToken();
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200));

        // 模拟运维直接改库禁用（不走命令，不写 Redis）
        int updated = jdbcTemplate.update("UPDATE sys_user SET status=0 WHERE id=?", shopAdminId);
        assertEquals(1, updated, "UPDATE 必须命中 1 行");
        Integer dbStatus = jdbcTemplate.queryForObject("SELECT status FROM sys_user WHERE id=?", Integer.class, shopAdminId);
        assertEquals(0, dbStatus, "库里的 status 应为 0");
        assertFalse(userStateGuard.isActive(shopAdminId), "UserStateGuard 必须看到禁用状态");

        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("账号已停用，请联系管理员"));

        // 恢复启用后，这张旧 token 还能用（没走 revokeBefore，只靠状态复核拦截）
        jdbcTemplate.update("UPDATE sys_user SET status=1 WHERE id=?", shopAdminId);
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void disableViaCommandRevokesPermanentlyAndFreshLoginWorks() throws Exception {
        String token = loginToken();
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200));

        // 走命令禁用 → 写 revokeBefore；再恢复启用，旧 token 也不该复活
        asPlatformAdmin();
        userSaveCmd.doCmd(Map.of("id", String.valueOf(shopAdminId), "username", "shopadmin", "status", "0"));
        userSaveCmd.doCmd(Map.of("id", String.valueOf(shopAdminId), "username", "shopadmin", "status", "1"));

        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));

        // 禁用之后重新登录的新 token 必须立刻可用（撤销时间点精确到毫秒，不误伤同秒新 token）
        String fresh = loginToken();
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + fresh))
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void resetPasswordRevokesOldToken() throws Exception {
        String token = loginToken();
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200));

        // 重置成同一个口令，验证重点在「旧 token 失效」而不是口令变化
        asPlatformAdmin();
        userResetPwdCmd.doCmd(Map.of("id", String.valueOf(shopAdminId), "newPassword", "123456"));

        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));

        String fresh = loginToken();
        mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + fresh))
                .andExpect(jsonPath("$.code").value(200));
    }

    private String loginToken() {
        Map<?, ?> result = (Map<?, ?>) loginCmd.doCmd(
                Map.of("username", "shopadmin", "password", "123456"));
        String token = (String) result.get("token");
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
