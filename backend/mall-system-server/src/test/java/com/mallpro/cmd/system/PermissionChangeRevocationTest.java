package com.mallpro.cmd.system;

import com.mallpro.entity.SysMenu;
import com.mallpro.security.JwtUtil;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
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
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【权限变更即时生效 · 验收】三端改进建议 ⑥
 *
 * 改造前：JWT 里的 permissions / roles 是签发时快照，改角色菜单后旧 token 仍带旧权限
 * 直到 24h 过期。现在权限相关的写命令完成后调 TokenGuardService.revokeAll（写
 * jwt:revokeBefore），该用户旧 token 下一请求立刻 401，重新登录即拿到新权限。
 *
 * 覆盖四个场景：
 *   1. system:role:assignMenu 改角色菜单 → 该角色下用户旧 token 立刻失效
 *   2. system:menu:save 改菜单权限码 → 持有该菜单的用户旧 token 立刻失效
 *   3. system:menu:delete 删菜单 → 持有该菜单的用户旧 token 立刻失效
 *   4. system:role:save 只改名不撤销（不误踢）；改 roleKey 才撤销
 *
 * 注意：JdbcTemplate 必须显式绑 @Primary 的 systemDs（见 TokenRevocationTest 注释：
 * 容器里唯一的 JdbcTemplate Bean 是 sharedJdbcTemplate，绑的是 mall_pro_learn）。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PermissionChangeRevocationTest {

    private static final String SUFFIX = Long.toString(System.currentTimeMillis());

    @Autowired private MockMvc mvc;
    @Autowired private LoginCmd loginCmd;
    @Autowired private RoleAssignMenuCmd roleAssignMenuCmd;
    @Autowired private RoleSaveCmd roleSaveCmd;
    @Autowired private MenuSaveCmd menuSaveCmd;
    @Autowired private MenuDeleteCmd menuDeleteCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private StringRedisTemplate redis;

    private JdbcTemplate jdbc;

    @Autowired
    void setSystemDataSource(@Qualifier("systemDs") DataSource systemDs) {
        this.jdbc = new JdbcTemplate(systemDs);
    }

    private final String username = "perm_" + SUFFIX;
    private Long roleId;
    private Long userId;
    private Long menuId;

    @BeforeEach
    void setUp() {
        // 用 shopadmin 的 BCrypt 哈希（口令 123456），临时用户可直接走登录命令拿 token
        String hash = jdbc.queryForObject(
                "SELECT password FROM sys_user WHERE username='shopadmin' AND tenant_id=1 AND deleted=0",
                String.class);
        jdbc.update("INSERT INTO sys_role(tenant_id, role_name, role_key, sort, status) VALUES(1,'权限测试角色',?,0,1)",
                "perm_role_" + SUFFIX);
        roleId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

        jdbc.update("INSERT INTO sys_user(tenant_id, username, password, nickname, status) VALUES(1,?,?,'权限测试',1)",
                username, hash);
        userId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

        jdbc.update("INSERT INTO sys_user_role(tenant_id, user_id, role_id) VALUES(1,?,?)", userId, roleId);
        assertNotNull(roleId);
        assertNotNull(userId);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM sys_user_role WHERE user_id=?", userId);
        jdbc.update("DELETE FROM sys_role_menu WHERE role_id=?", roleId);
        if (menuId != null) {
            jdbc.update("DELETE FROM sys_role_menu WHERE menu_id=?", menuId);
            jdbc.update("DELETE FROM sys_menu WHERE id=?", menuId);
        }
        jdbc.update("DELETE FROM sys_user WHERE id=?", userId);
        jdbc.update("DELETE FROM sys_role WHERE id=?", roleId);
        redis.delete("jwt:revokeBefore:admin:" + userId);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void assignMenuRevokesAffectedUsers() throws Exception {
        String token = login();
        expectWhoami(token, 200);

        asTenantRoleAdmin();
        roleAssignMenuCmd.doCmd(Map.of("roleId", String.valueOf(roleId), "menuIds", "1"));

        expectWhoami(token, 401);
        // 重新登录拿到的新 token 立刻可用（毫秒比较不误伤）
        expectWhoami(login(), 200);
    }

    @Test
    void menuPermissionChangeRevokesHolders() throws Exception {
        asPlatformAdmin();
        Map<String, String> p = new HashMap<>();
        p.put("menuName", "权限测试按钮-" + SUFFIX);
        p.put("menuType", "F");
        p.put("parentId", "0");
        p.put("permission", "test:perm:" + SUFFIX);
        menuId = ((SysMenu) menuSaveCmd.doCmd(p)).getId();
        jdbc.update("INSERT INTO sys_role_menu(tenant_id, role_id, menu_id) VALUES(1,?,?)", roleId, menuId);

        String token = login();
        expectWhoami(token, 200);

        // 改权限码（权限语义变了）→ 撤销
        asPlatformAdmin();
        p.put("id", String.valueOf(menuId));
        p.put("permission", "test:perm2:" + SUFFIX);
        menuSaveCmd.doCmd(p);

        expectWhoami(token, 401);
        expectWhoami(login(), 200);
    }

    @Test
    void menuRenameDoesNotRevoke() throws Exception {
        asPlatformAdmin();
        Map<String, String> p = new HashMap<>();
        p.put("menuName", "权限测试菜单-" + SUFFIX);
        p.put("menuType", "F");
        p.put("parentId", "0");
        p.put("permission", "test:rename:" + SUFFIX);
        menuId = ((SysMenu) menuSaveCmd.doCmd(p)).getId();
        jdbc.update("INSERT INTO sys_role_menu(tenant_id, role_id, menu_id) VALUES(1,?,?)", roleId, menuId);

        String token = login();
        expectWhoami(token, 200);

        // 只改名字 + 排序，权限码没变 → 不应踢人
        asPlatformAdmin();
        p.put("id", String.valueOf(menuId));
        p.put("menuName", "权限测试菜单-改名-" + SUFFIX);
        p.put("sort", "5");
        menuSaveCmd.doCmd(p);

        expectWhoami(token, 200);
    }

    @Test
    void deleteMenuRevokesHolders() throws Exception {
        asPlatformAdmin();
        Map<String, String> p = new HashMap<>();
        p.put("menuName", "权限测试待删菜单-" + SUFFIX);
        p.put("menuType", "C");
        p.put("path", "/perm-del-" + SUFFIX);
        p.put("parentId", "0");
        p.put("permission", "test:del:" + SUFFIX);
        menuId = ((SysMenu) menuSaveCmd.doCmd(p)).getId();
        jdbc.update("INSERT INTO sys_role_menu(tenant_id, role_id, menu_id) VALUES(1,?,?)", roleId, menuId);

        String token = login();
        expectWhoami(token, 200);

        asPlatformAdmin();
        menuDeleteCmd.doCmd(Map.of("id", String.valueOf(menuId)));

        expectWhoami(token, 401);
        expectWhoami(login(), 200);
    }

    @Test
    void roleRenameKeepsTokenButRoleKeyChangeRevokes() throws Exception {
        String token = login();
        expectWhoami(token, 200);

        // 只改角色名，roleKey/status 未变 → 不撤销
        asPlatformAdmin();
        Map<String, String> rename = new HashMap<>();
        rename.put("id", String.valueOf(roleId));
        rename.put("roleName", "权限测试角色-改名");
        rename.put("roleKey", "perm_role_" + SUFFIX);
        rename.put("status", "1");
        roleSaveCmd.doCmd(rename);
        expectWhoami(token, 200);

        // 改 roleKey → 旧 token 里的 roles claim 已过时，撤销
        // 上面的 expectWhoami 走 MockMvc 会被 JwtAuthFilter finally 清掉上下文，需重设
        asPlatformAdmin();
        Map<String, String> changeKey = new HashMap<>(rename);
        changeKey.put("roleKey", "perm_role_new_" + SUFFIX);
        roleSaveCmd.doCmd(changeKey);
        expectWhoami(token, 401);
        expectWhoami(login(), 200);
    }

    // ---------- helpers ----------

    private String login() {
        Map<?, ?> result = (Map<?, ?>) loginCmd.doCmd(
                Map.of("username", username, "password", "123456"));
        String token = (String) result.get("token");
        assertNotNull(token, "登录必须成功");
        return token;
    }

    private void expectWhoami(String token, int expectedCode) throws Exception {
        var res = mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token));
        if (expectedCode == 401) {
            res.andExpect(jsonPath("$.code").value(401))
               .andExpect(jsonPath("$.msg").value("登录已失效，请重新登录"));
        } else {
            res.andExpect(jsonPath("$.code").value(expectedCode));
        }
    }

    private void asPlatformAdmin() {
        LoginUser user = new LoginUser();
        user.setUserId(1L);
        user.setTenantId(0L);
        user.setUsername("tester");
        user.setRoles(List.of("super_admin"));
        user.setPermissions(List.of());
        UserContext.set(user);
        TenantContext.set(0L);
    }

    private void asTenantRoleAdmin() {
        LoginUser user = new LoginUser();
        user.setUserId(1L);
        user.setTenantId(1L);
        user.setUsername("tester");
        user.setRoles(List.of("shop_admin"));
        user.setPermissions(List.of("system:role:list"));
        UserContext.set(user);
        TenantContext.set(1L);
    }
}
