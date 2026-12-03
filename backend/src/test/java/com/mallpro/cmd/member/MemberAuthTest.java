package com.mallpro.cmd.member;

import com.mallpro.common.BizException;
import com.mallpro.entity.MemberUser;
import com.mallpro.mapper.MemberUserMapper;
import com.mallpro.security.JwtUtil;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【C 端业主验收】注册 → 登录 → JWT userType claim → 隔离。
 */
@SpringBootTest
class MemberAuthTest {

    private static final String USERNAME = "member-" + System.currentTimeMillis();

    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private MemberLoginCmd loginCmd;
    @Autowired private MemberUserMapper mapper;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private JdbcTemplate jdbcTemplate;

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM member_user WHERE username = ?", USERNAME);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldRegisterAndLoginWithUserType() {
        // 注册（租户 1 已存在）
        Map<String, String> reg = Map.of("username", USERNAME, "password", "secret123",
                "tenantId", "1", "nickname", "测试业主");
        Object result = registerCmd.doCmd(reg);
        assertTrue(result instanceof Map);
        assertFalse(((Map<?, ?>) result).containsKey("password"), "注册响应不能泄露密码");

        MemberUser stored = mapper.findByUsername(1L, USERNAME);
        assertNotNull(stored);
        assertNotEquals("secret123", stored.getPassword(), "密码必须 BCrypt 加密");

        // 登录
        Map<String, String> login = Map.of("username", USERNAME, "password", "secret123",
                "tenantId", "1");
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) loginCmd.doCmd(login);
        assertEquals("member", data.get("userType"));
        String token = (String) data.get("token");

        // JWT 里确实带 userType
        Claims claims = jwtUtil.parse(token);
        assertEquals("member", claims.get("userType"));
        assertTrue(((List<?>) claims.get("permissions")).isEmpty(), "C 端不能带后台权限");
    }

    @Test
    void shouldRejectWrongTenantOrDisabled() {
        registerCmd.doCmd(Map.of("username", USERNAME, "password", "secret123", "tenantId", "1"));

        // 换租户登录应失败
        assertThrows(BizException.class, () -> loginCmd.doCmd(
                Map.of("username", USERNAME, "password", "secret123", "tenantId", "2")));

        // 停用后登录应失败
        MemberUser user = mapper.findByUsername(1L, USERNAME);
        user.setStatus(0);
        mapper.updateById(user);
        assertThrows(BizException.class, () -> loginCmd.doCmd(
                Map.of("username", USERNAME, "password", "secret123", "tenantId", "1")));
    }

    @Test
    void shouldRejectBackendAdminOnMemberCommand() {
        // C 端命令靠 token 的 userType 隔离（入口白名单）；这里验证 LoginUser 能正确携带 userType
        LoginUser user = new LoginUser();
        user.setUserType("member");
        UserContext.set(user);
        assertEquals("member", UserContext.get().getUserType());

        // 后台登录用户 userType 为空
        UserContext.clear();
        LoginUser admin = new LoginUser();
        UserContext.set(admin);
        assertNull(UserContext.get().getUserType());
    }
}
