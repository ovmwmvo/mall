package com.mallpro.cmd.tenant;

import com.mallpro.common.BizException;
import com.mallpro.entity.SysTenant;
import com.mallpro.mapper.shared.SysTenantMapper;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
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
 * 【平台 admin 租户管理验收】
 * 用独立 tenant_code（test_ 前缀）造数据，结束后物理清理。
 */
@SpringBootTest
class TenantAdminCmdTest {

    private static final String CODE = "test-" + System.currentTimeMillis();

    @Autowired private TenantListCmd listCmd;
    @Autowired private TenantCreateCmd createCmd;
    @Autowired private TenantUpdateCmd updateCmd;
    @Autowired private TenantEnableCmd enableCmd;
    @Autowired private TenantDisableCmd disableCmd;
    @Autowired private SysTenantMapper mapper;
    @Autowired @Qualifier("sharedJdbcTemplate") private JdbcTemplate jdbcTemplate;

    private Long createdId;

    @BeforeEach
    void setUp() {
        loginAs(0L, "super_admin", "admin");
    }

    @AfterEach
    void tearDown() {
        if (createdId != null) {
            jdbcTemplate.update("DELETE FROM sys_tenant WHERE id = ?", createdId);
        }
        jdbcTemplate.update("DELETE FROM sys_tenant WHERE tenant_code = ?", CODE);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldCreateUpdateEnableDisableAndRejectDuplicate() {
        Object created = createCmd.doCmd(Map.of("tenantName", "压测小区", "tenantCode", CODE));
        createdId = ((SysTenant) created).getId();
        assertNotNull(createdId);
        assertEquals(1, ((SysTenant) created).getStatus());

        // 重复编码必须被拒（含逻辑删除行）
        assertThrows(BizException.class, () ->
                createCmd.doCmd(Map.of("tenantName", "重名小区", "tenantCode", CODE)));

        Object updated = updateCmd.doCmd(Map.of("id", String.valueOf(createdId), "tenantName", "改名小区"));
        assertEquals("改名小区", ((SysTenant) updated).getTenantName());

        disableCmd.doCmd(Map.of("id", String.valueOf(createdId)));
        assertEquals(0, mapper.selectById(createdId).getStatus());
        disableCmd.doCmd(Map.of("id", String.valueOf(createdId)));   // 幂等
        assertEquals(0, mapper.selectById(createdId).getStatus());

        enableCmd.doCmd(Map.of("id", String.valueOf(createdId)));
        assertEquals(1, mapper.selectById(createdId).getStatus());

        Object list = listCmd.doCmd(Map.of("pageNum", "1", "pageSize", "10", "tenantName", "改名小区"));
        assertNotNull(list);
    }

    @Test
    void shouldRejectNonPlatformUser() {
        loginAs(1L, "shop_admin", "shopadmin");
        // AppController 的真实流程是 validate → doCmd，所以权限拒绝发生在 validate
        assertThrows(BizException.class, () -> listCmd.validate(Map.of()));
        Map<String, String> params = Map.of("tenantName", "越权小区", "tenantCode", "evil-" + CODE);
        assertThrows(BizException.class, () -> createCmd.validate(params));
    }

    @Test
    void shouldRejectDisablingPlatformItself() {
        Map<String, String> params = Map.of("id", "0");
        assertThrows(BizException.class, () -> disableCmd.validate(params));
    }

    private void loginAs(Long tenantId, String role, String username) {
        LoginUser user = new LoginUser();
        user.setUserId(1L);
        user.setTenantId(tenantId);
        user.setUsername(username);
        user.setRoles(List.of(role));
        user.setPermissions(List.of());
        UserContext.set(user);
        TenantContext.set(tenantId);
    }
}
