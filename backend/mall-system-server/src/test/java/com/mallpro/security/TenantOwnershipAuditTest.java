package com.mallpro.security;

import com.mallpro.cmd.system.RoleAssignMenuCmd;
import com.mallpro.cmd.system.RoleMenuIdsCmd;
import com.mallpro.cmd.system.RoleSaveCmd;
import com.mallpro.cmd.system.UserDeleteCmd;
import com.mallpro.cmd.system.UserResetPwdCmd;
import com.mallpro.cmd.system.UserSaveCmd;
import com.mallpro.common.BizException;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 【A01 归属覆盖审计 · system 域回归】
 *
 * 修复前：UserSave/UserDelete/UserResetPwd/RoleSave/RoleAssignMenu/RoleMenuIds
 * 仅按 id 操作，没有校验目标用户/角色是否属于当前租户——商户管理员（tenant 1）
 * 可改平台超管（tenant 0）的资料、禁用/删除/重置其口令，或改超管角色权限。
 *
 * 修复后：非平台租户操作他租户对象统一 404「用户/角色不存在」（防枚举），
 * 平台 tenant 0 保持跨租户管理能力。
 */
@SpringBootTest
class TenantOwnershipAuditTest {

    @Autowired private UserSaveCmd userSaveCmd;
    @Autowired private UserDeleteCmd userDeleteCmd;
    @Autowired private UserResetPwdCmd userResetPwdCmd;
    @Autowired private RoleSaveCmd roleSaveCmd;
    @Autowired private RoleAssignMenuCmd roleAssignMenuCmd;
    @Autowired private RoleMenuIdsCmd roleMenuIdsCmd;
    private JdbcTemplate jdbcTemplate;

    // 与 TokenRevocationTest 同坑：system 进程有两个 DataSource，
    // 必须显式用 systemDs，否则 @Autowired JdbcTemplate 可能指向 shared 库。
    @Autowired
    void setSystemDataSource(@Qualifier("systemDs") DataSource ds) {
        this.jdbcTemplate = new JdbcTemplate(ds);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM sys_user WHERE username LIKE 'a01audit-%'");
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void tenantAdminCannotTouchOtherTenantUsers() {
        Long platformUserId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_user WHERE tenant_id = 0 AND username = 'admin' AND deleted = 0", Long.class);
        String oldNickname = jdbcTemplate.queryForObject(
                "SELECT nickname FROM sys_user WHERE id = ?", String.class, platformUserId);
        String oldHash = jdbcTemplate.queryForObject(
                "SELECT password FROM sys_user WHERE id = ?", String.class, platformUserId);

        loginAs(1L, "shop_admin");

        assertNotFound("用户不存在", () -> userSaveCmd.doCmd(Map.of(
                "id", String.valueOf(platformUserId), "username", "admin", "nickname", "被篡改", "status", "0")));
        assertNotFound("用户不存在", () -> userDeleteCmd.doCmd(Map.of("id", String.valueOf(platformUserId))));
        assertNotFound("用户不存在", () -> userResetPwdCmd.doCmd(Map.of(
                "id", String.valueOf(platformUserId), "newPassword", "hacked123")));

        assertEquals(oldNickname, jdbcTemplate.queryForObject(
                "SELECT nickname FROM sys_user WHERE id = ?", String.class, platformUserId));
        assertEquals(oldHash, jdbcTemplate.queryForObject(
                "SELECT password FROM sys_user WHERE id = ?", String.class, platformUserId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT status FROM sys_user WHERE id = ?", Integer.class, platformUserId));
    }

    @Test
    void tenantAdminCannotTouchOtherTenantRoles() {
        Long superRoleId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_role WHERE tenant_id = 0 AND role_key = 'super_admin' AND deleted = 0", Long.class);

        loginAs(1L, "shop_admin");

        assertNotFound("角色不存在", () -> roleSaveCmd.doCmd(Map.of(
                "id", String.valueOf(superRoleId), "roleName", "被篡改", "roleKey", "super_admin", "status", "0")));
        assertNotFound("角色不存在", () -> roleAssignMenuCmd.doCmd(Map.of(
                "roleId", String.valueOf(superRoleId), "menuIds", "")));
        assertNotFound("角色不存在", () -> roleMenuIdsCmd.doCmd(Map.of("roleId", String.valueOf(superRoleId))));
    }

    @Test
    void platformAdminStillCanManageTenantObjects() {
        loginAs(0L, "super_admin");
        String username = "a01audit-" + System.nanoTime();
        Map<String, String> create = Map.of("username", username, "password", "secret123",
                "nickname", "初始", "status", "1");
        // 平台新增时默认写入当前租户 0，这里手动挪到租户 1 模拟租户用户
        @SuppressWarnings("unchecked")
        com.mallpro.entity.SysUser created = (com.mallpro.entity.SysUser) userSaveCmd.doCmd(create);
        jdbcTemplate.update("UPDATE sys_user SET tenant_id = 1 WHERE id = ?", created.getId());

        // 平台 tenant 0 跨租户编辑/重置密码仍可用
        userSaveCmd.doCmd(Map.of("id", String.valueOf(created.getId()), "username", username,
                "nickname", "平台改名", "status", "1"));
        assertEquals("平台改名", jdbcTemplate.queryForObject(
                "SELECT nickname FROM sys_user WHERE id = ?", String.class, created.getId()));
        userResetPwdCmd.doCmd(Map.of("id", String.valueOf(created.getId()), "newPassword", "newpass123"));
    }

    private void assertNotFound(String msg, Runnable action) {
        BizException ex = assertThrows(BizException.class, action::run);
        assertEquals(404, ex.getCode());
        assertTrue(ex.getMessage().contains(msg), "实际文案：" + ex.getMessage());
    }

    private void loginAs(Long tenantId, String role) {
        LoginUser user = new LoginUser();
        user.setUserId(1L);
        user.setTenantId(tenantId);
        user.setUsername("tester");
        user.setRoles(List.of(role));
        user.setPermissions(List.of());
        UserContext.set(user);
        TenantContext.set(tenantId);
    }
}
