package com.mallpro.cmd.tenant;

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
import org.springframework.beans.factory.annotation.Qualifier;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【租户启停 → 后台登录闸门验收】system-server 侧
 *
 * 第 10 期拆分后，C 端 member 登录归主服务、租户启停命令归本进程。
 * 本测试只验证本进程内的：后台登录闸门 + 已签发 token 的租户闸门 + 平台豁免。
 * C 端登录闸门由主服务的集成测试覆盖。
 */
@SpringBootTest
class TenantDisableLoginTest {

    private static final long DEMO_TENANT_ID = 1L;

    @Autowired private TenantDisableCmd disableCmd;
    @Autowired private TenantEnableCmd enableCmd;
    @Autowired private LoginCmd loginCmd;
    @Autowired private TenantAccessGuard guard;
    @Autowired @Qualifier("sharedJdbcTemplate") private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() { loginAsPlatformAdmin(); }

    @AfterEach
    void tearDown() {
        jdbc.update("UPDATE sys_tenant SET status = 1 WHERE id = ?", DEMO_TENANT_ID);
        guard.invalidate(DEMO_TENANT_ID);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldBlockAdminLoginWhenTenantDisabled() {
        assertTrue(((Map<?, ?>) loginCmd.doCmd(Map.of("username", "shopadmin", "password", "123456")))
                .containsKey("token"));

        disableCmd.doCmd(Map.of("id", String.valueOf(DEMO_TENANT_ID)));
        BizException err = assertThrows(BizException.class,
                () -> loginCmd.doCmd(Map.of("username", "shopadmin", "password", "123456")));
        assertEquals("租户已停用，请联系平台管理员", err.getMessage());
    }

    @Test
    void shouldKeepPlatformAdminLoginWorking() {
        disableCmd.doCmd(Map.of("id", String.valueOf(DEMO_TENANT_ID)));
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
        assertFalse(guard.isActive(DEMO_TENANT_ID));
        assertThrows(BizException.class, () -> guard.assertLoginAllowed(DEMO_TENANT_ID));
        enableCmd.doCmd(Map.of("id", String.valueOf(DEMO_TENANT_ID)));
        assertTrue(guard.isActive(DEMO_TENANT_ID));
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
