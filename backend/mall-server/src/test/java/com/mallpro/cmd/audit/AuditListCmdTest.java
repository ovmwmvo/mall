package com.mallpro.cmd.audit;

import com.mallpro.common.BizException;
import com.mallpro.config.AppController;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import com.mallpro.entity.SysAuditLog;
import com.mallpro.mapper.AuditLogMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【审计日志验收】脱敏 + 查询权限 + 筛选
 */
@SpringBootTest
class AuditListCmdTest {

    @Autowired private AuditListCmd cmd;
    @Autowired private AuditLogMapper mapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long testLogId;

    @BeforeEach
    void setUp() {
        LoginUser admin = new LoginUser();
        admin.setUserId(1L);
        admin.setTenantId(0L);
        admin.setUsername("admin");
        admin.setRoles(List.of("super_admin"));
        UserContext.set(admin);
        TenantContext.set(0L);

        SysAuditLog log = new SysAuditLog();
        log.setServiceCode("test:audit:cmd");
        log.setUsername("test-user");
        log.setTenantId(0L);
        log.setSuccess(1);
        log.setCostMs(12L);
        log.setParams("{password=******}");
        mapper.insert(log);
        testLogId = log.getId();
    }

    @AfterEach
    void tearDown() {
        if (testLogId != null) jdbcTemplate.update("DELETE FROM sys_audit_log WHERE id = ?", testLogId);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldListWithFilters() {
        Object result = cmd.doCmd(Map.of(
                "serviceCode", "test:audit:cmd", "success", "1", "pageNum", "1", "pageSize", "10"));
        assertNotNull(result);
        assertTrue(result instanceof com.mallpro.common.PageResult);
        com.mallpro.common.PageResult<?> page = (com.mallpro.common.PageResult<?>) result;
        assertTrue(page.getTotal() >= 1);
    }

    @Test
    void shouldRejectInvalidDate() {
        Map<String, String> params = Map.of("startDate", "2026/12/01");
        assertThrows(BizException.class, () -> cmd.validate(params));
    }

    @Test
    void shouldRejectShopAdmin() {
        LoginUser shop = new LoginUser();
        shop.setTenantId(1L);
        shop.setRoles(List.of("shop_admin"));
        UserContext.set(shop);
        TenantContext.set(1L);
        assertThrows(BizException.class, () -> cmd.validate(Map.of()));
    }

    @Test
    void shouldMaskSensitiveParamsAtSource() throws Exception {
        // 直接测 AppController 的脱敏方法（私有，反射调用）
        Method method = AppController.class.getDeclaredMethod("maskParams", Map.class);
        method.setAccessible(true);
        AppController controller = new AppController(null, null);   // 脱敏是纯函数，不依赖注入的字段
        @SuppressWarnings("unchecked")
        Map<String, String> masked = (Map<String, String>) method.invoke(controller,
                (Object) Map.of("username", "u1", "password", "secret123", "token", "abc"));
        assertEquals("******", masked.get("password"));
        assertEquals("******", masked.get("token"));
        assertEquals("u1", masked.get("username"), "非敏感字段不变");
    }
}
