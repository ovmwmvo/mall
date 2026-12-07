package com.mallpro.cmd.system;

import com.mallpro.common.BizException;
import com.mallpro.entity.SysMenu;
import com.mallpro.mapper.system.SysMenuMapper;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【菜单 CRUD 验收】
 * 用 test_ 前缀造数据，结束后物理清理。覆盖：新增/编辑、防环、权限码唯一、删除保护、越权。
 */
@SpringBootTest
class MenuCrudCmdTest {

    @Autowired private MenuSaveCmd saveCmd;
    @Autowired private MenuDeleteCmd deleteCmd;
    @Autowired private SysMenuMapper menuMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long parentId;
    private Long childId;
    // 第 11 期修正：原来是 static 常量，两个测试方法共用同一个权限码，
    // 后跑的那个会撞"权限码已被使用"（前者的逻辑删除行有时没被 teardown 清掉）。
    // 改成实例字段，每个测试方法 JVM 创建新实例时各自生成，天然隔离。
    private final String PERM = "test:menu:" + System.nanoTime();

    @BeforeEach
    void setUp() {
        loginAs(0L, "super_admin");
    }

    @AfterEach
    void tearDown() {
        if (childId != null) jdbcTemplate.update("DELETE FROM sys_role_menu WHERE menu_id = ?", childId);
        if (parentId != null) jdbcTemplate.update("DELETE FROM sys_role_menu WHERE menu_id = ?", parentId);
        jdbcTemplate.update("DELETE FROM sys_menu WHERE permission LIKE 'test:menu:%'");
        jdbcTemplate.update("DELETE FROM sys_menu WHERE menu_name LIKE '测试菜单%'");
        UserContext.clear();
        TenantContext.clear();
        parentId = null;
        childId = null;
    }

    @Test
    void shouldCreateEditAndRejectDuplicatePermission() {
        Map<String, String> p = new HashMap<>();
        p.put("menuName", "测试菜单-父");
        p.put("menuType", "M");
        p.put("path", "/test-parent");
        p.put("permission", PERM);
        p.put("sort", "9");

        SysMenu parent = (SysMenu) saveCmd.doCmd(p);
        parentId = parent.getId();
        assertNotNull(parentId);
        assertEquals(0L, parent.getTenantId());      // 平台菜单 tenant 恒为 0
        assertEquals(1, parent.getStatus());

        // 同一权限码重复 → 拒绝
        assertThrows(BizException.class, () -> saveCmd.doCmd(p));

        // 编辑：改名 + 改权限码，自己不算重复
        p.put("id", String.valueOf(parentId));
        p.put("menuName", "测试菜单-改名");
        SysMenu updated = (SysMenu) saveCmd.doCmd(p);
        assertEquals("测试菜单-改名", updated.getMenuName());
    }

    @Test
    void shouldRejectCycleAndProtectedDelete() {
        Map<String, String> parentParam = new HashMap<>();
        parentParam.put("menuName", "测试菜单-父2");
        parentParam.put("menuType", "M");
        parentParam.put("path", "/test-parent2");
        parentParam.put("permission", PERM);
        parentId = ((SysMenu) saveCmd.doCmd(parentParam)).getId();

        Map<String, String> childParam = new HashMap<>();
        childParam.put("menuName", "测试菜单-子");
        childParam.put("menuType", "C");
        childParam.put("path", "/test-child");
        childParam.put("parentId", String.valueOf(parentId));
        childId = ((SysMenu) saveCmd.doCmd(childParam)).getId();

        // 把父菜单的 parentId 指向自己的孩子 → 拒绝（防环）
        parentParam.put("id", String.valueOf(parentId));
        parentParam.put("parentId", String.valueOf(childId));
        assertThrows(BizException.class, () -> saveCmd.doCmd(parentParam));

        // 父菜单有子 → 不允许删
        assertThrows(BizException.class,
                () -> deleteCmd.doCmd(Map.of("id", String.valueOf(parentId))));

        // 叶子可删，删完再删父即可
        deleteCmd.doCmd(Map.of("id", String.valueOf(childId)));
        childId = null;
        deleteCmd.doCmd(Map.of("id", String.valueOf(parentId)));
        parentId = null;
    }

    @Test
    void shouldRejectNonPlatformUser() {
        loginAs(1L, "shop_admin");
        assertThrows(BizException.class,
                () -> saveCmd.validate(Map.of("menuName", "越权菜单", "menuType", "C")));
    }

    @Test
    void shouldRejectInvalidParams() {
        assertThrows(BizException.class,
                () -> saveCmd.validate(Map.of("menuName", "坏类型", "menuType", "X")));
        assertThrows(BizException.class,
                () -> saveCmd.validate(Map.of("menuName", "坏权限码", "menuType", "C",
                        "permission", "Bad Code!")));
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
