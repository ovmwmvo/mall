package com.mallpro.cmd.tenant;

import com.mallpro.cmd.member.MemberLoginCmd;
import com.mallpro.cmd.member.MemberRegisterCmd;
import com.mallpro.cmd.system.LoginCmd;
import com.mallpro.common.BizException;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.service.TenantAccessGuard;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【租户启停 → 登录闸门验收】
 *
 * 停用 tenant:disable 过去只改 status，本测试把三道闸门锁死：
 *   1) C 端业主登录（MemberLoginCmd）
 *   2) 后台账号登录（LoginCmd）
 *   3) 已签发 token 的请求闸门（TenantAccessGuard.isActive，JwtAuthFilter 调用）
 * 平台 tenant_id=0 必须豁免，否则停掉一个商户会连平台超管一起锁在门外。
 *
 * 用库里已有的示例商户 tenant 1（有 shopadmin 后台账号 + shop_admin 角色），
 * 避免为测试另造一套 RBAC 关联。@AfterEach 强制恢复 status=1。
 */
@SpringBootTest
class TenantDisableLoginTest {

    private static final long DEMO_TENANT_ID = 1L;
    private static final String MEMBER_NAME = "test_login_" + System.currentTimeMillis();

    @Autowired private TenantDisableCmd disableCmd;
    @Autowired private TenantEnableCmd enableCmd;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private MemberLoginCmd memberLoginCmd;
    @Autowired private LoginCmd loginCmd;
    @Autowired private TenantAccessGuard guard;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        loginAsPlatformAdmin();
        // 注册业主（注册命令本身也会校验租户状态，正常态下应成功）
        registerCmd.doCmd(Map.of("username", MEMBER_NAME, "password", "Passw0rd!",
                "tenantId", String.valueOf(DEMO_TENANT_ID)));
        guard.invalidate(DEMO_TENANT_ID);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("UPDATE sys_tenant SET status = 1 WHERE id = ?", DEMO_TENANT_ID);
        guard.invalidate(DEMO_TENANT_ID);
        jdbc.update("DELETE FROM member_user WHERE username = ?", MEMBER_NAME);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldBlockBothLoginEntriesWhenTenantDisabled() {
        // 停用前：两条登录链都通
        assertTrue(((Map<?, ?>) memberLoginCmd.doCmd(memberParams())).containsKey("token"));
        assertTrue(((Map<?, ?>) loginCmd.doCmd(Map.of("username", "shopadmin", "password", "123456")))
                .containsKey("token"));

        disableCmd.doCmd(Map.of("id", String.valueOf(DEMO_TENANT_ID)));

        BizException memberErr = assertThrows(BizException.class,
                () -> memberLoginCmd.doCmd(memberParams()));
        assertEquals("租户已停用，请联系平台管理员", memberErr.getMessage());

        BizException adminErr = assertThrows(BizException.class,
                () -> loginCmd.doCmd(Map.of("username", "shopadmin", "password", "123456")));
        assertEquals("租户已停用，请联系平台管理员", adminErr.getMessage());
    }

    @Test
    void shouldKeepPlatformAdminLoginWorking() {
        disableCmd.doCmd(Map.of("id", String.valueOf(DEMO_TENANT_ID)));

        // 平台超管 tenant_id=0，不随商户启停
        Map<?, ?> result = (Map<?, ?>) loginCmd.doCmd(
                Map.of("username", "admin", "password", "123456"));
        assertEquals(0L, ((Number) result.get("tenantId")).longValue());
        assertFalse(guard.isActive(DEMO_TENANT_ID));
        assertTrue(guard.isActive(0L));
    }

    @Test
    void shouldInvalidateOldTokenImmediatelyAndRecoverOnEnable() {
        assertTrue(guard.isActive(DEMO_TENANT_ID));

        disableCmd.doCmd(Map.of("id", String.valueOf(DEMO_TENANT_ID)));
        // disable 已 invalidate，旧 token 请求闸门立刻失效（不等 5s 缓存）
        assertFalse(guard.isActive(DEMO_TENANT_ID));
        assertThrows(BizException.class, () -> guard.assertLoginAllowed(DEMO_TENANT_ID));

        enableCmd.doCmd(Map.of("id", String.valueOf(DEMO_TENANT_ID)));
        assertTrue(guard.isActive(DEMO_TENANT_ID));
        assertTrue(((Map<?, ?>) memberLoginCmd.doCmd(memberParams())).containsKey("token"));
    }

    @Test
    void shouldRejectRegistrationForDisabledTenant() {
        disableCmd.doCmd(Map.of("id", String.valueOf(DEMO_TENANT_ID)));
        BizException e = assertThrows(BizException.class, () -> registerCmd.doCmd(
                Map.of("username", MEMBER_NAME + "_b", "password", "Passw0rd!",
                        "tenantId", String.valueOf(DEMO_TENANT_ID))));
        assertEquals("小区/商家不存在或已停用", e.getMessage());
    }

    private Map<String, String> memberParams() {
        return Map.of("username", MEMBER_NAME, "password", "Passw0rd!",
                "tenantId", String.valueOf(DEMO_TENANT_ID));
    }

    private void loginAsPlatformAdmin() {
        LoginUser user = new LoginUser();
        user.setUserId(1L);
        user.setTenantId(0L);
        user.setUsername("admin");
        user.setRoles(List.of("super_admin"));
        user.setPermissions(List.of());
        UserContext.set(user);
        TenantContext.set(0L);
    }
}
