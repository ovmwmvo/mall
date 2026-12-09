package com.mallpro.cmd.system;

import com.mallpro.common.BizException;
import com.mallpro.entity.SysTenant;
import com.mallpro.mapper.shared.SysTenantMapper;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【三端体系 · 配额硬拦】2026-12-09
 *
 * 这个测试放在 system-server 是因为：真分库后 mall_server 对 sys_tenant 只有 SELECT，
 * 只有 mall_system 有 sys_tenant 的 CRUD 权限（见 service-accounts.sql）。
 * 测试要构造"配额=1"的租户，必须用有权限的账号。
 *
 * 验证：
 *   1. 达到 maxUsers 后建后台账号被拒
 *   2. 平台 tenant 0 不受配额限制
 *   3. 配额为 NULL 的老租户不误拦
 */
@SpringBootTest
class TenantQuotaTest {

    private static final String CODE = "quota-test-" + System.currentTimeMillis();

    @Autowired private UserSaveCmd userSaveCmd;
    @Autowired private SysTenantMapper tenantMapper;
    @Autowired private SysUserMapper userMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long tenantId;

    @BeforeEach
    void setUp() {
        SysTenant t = new SysTenant();
        t.setTenantName("配额测试租户");
        t.setTenantCode(CODE);
        t.setStatus(1);
        t.setMaxUsers(1);        // 只放 1 个后台账号
        t.setMaxMembers(500);
        tenantMapper.insert(t);
        tenantId = t.getId();
        TenantContext.set(tenantId);   // 模拟当前登录租户
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM sys_user WHERE tenant_id = ?", tenantId);
        jdbcTemplate.update("DELETE FROM sys_tenant WHERE id = ?", tenantId);
        TenantContext.clear();
    }

    @Test
    void shouldRejectWhenQuotaFull() {
        userSaveCmd.doCmd(Map.of("username", "quota-u1-" + System.currentTimeMillis(),
                "password", "secret123"));
        BizException ex = assertThrows(BizException.class, () ->
                userSaveCmd.doCmd(Map.of("username", "quota-u2-" + System.currentTimeMillis(),
                        "password", "secret123")));
        assertTrue(ex.getMessage().contains("后台账号配额已满"), ex.getMessage());
    }

    @Test
    void shouldNotBlockPlatformTenantZero() {
        TenantContext.set(0L);
        // 平台租户 maxUsers 临时改成 1，仍应能建第二个账号
        SysTenant platform = tenantMapper.selectById(0L);
        assertNotNull(platform, "平台租户 0 应存在");
        int old = platform.getMaxUsers() == null ? 9999 : platform.getMaxUsers();
        platform.setMaxUsers(1);
        tenantMapper.updateById(platform);
        String suffix = System.currentTimeMillis() + "-";
        try {
            assertDoesNotThrow(() -> userSaveCmd.doCmd(Map.of(
                    "username", "plat-u1-" + suffix, "password", "secret123")));
            assertDoesNotThrow(() -> userSaveCmd.doCmd(Map.of(
                    "username", "plat-u2-" + suffix, "password", "secret123")));
        } finally {
            platform.setMaxUsers(old);
            tenantMapper.updateById(platform);
            jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'plat-u%-" + suffix + "'");
        }
    }

    @Test
    void shouldNotBlockWhenQuotaIsNull() {
        // 老租户迁移前 quota 可能为 NULL —— 不能误拦
        SysTenant t = tenantMapper.selectById(tenantId);
        t.setMaxUsers(null);
        tenantMapper.updateById(t);
        assertDoesNotThrow(() -> userSaveCmd.doCmd(Map.of(
                "username", "noquota-" + System.currentTimeMillis(), "password", "secret123")));
    }
}
