package com.mallpro.security;

import com.mallpro.cmd.system.LoginCmd;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【用户列表响应脱敏 · 回归防漂移】
 *
 * 第 10 期文档记录过「system:user:list 返回了 password 哈希」，第 11 期已在
 * SysUser.password 上加 @JsonIgnore 修复（@JsonIgnore 只影响 JSON 输出，不影响 MyBatis 读写
 * 与登录验密）。本测试把这个历史缺陷钉成回归用例：将来若有人去掉注解或改用 Map 投影，
 * 会立刻失败。
 */
@SpringBootTest
@AutoConfigureMockMvc
class UserListPasswordMaskTest {

    @Autowired private MockMvc mvc;
    @Autowired private LoginCmd loginCmd;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private StringRedisTemplate redis;

    private String accessJti;
    private String refreshJti;
    private Long userId;

    @AfterEach
    void tearDown() {
        for (String jti : new String[]{accessJti, refreshJti}) {
            if (jti == null) continue;
            redis.delete("jwt:refresh:" + jti);
            redis.delete("jwt:blacklist:" + jti);
        }
        if (userId != null) redis.delete("jwt:refreshUser:admin:" + userId);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void userListNeverReturnsPasswordHash() throws Exception {
        Map<?, ?> result = (Map<?, ?>) loginCmd.doCmd(Map.of("username", "admin", "password", "123456"));
        String token = (String) result.get("token");
        String refresh = (String) result.get("refreshToken");
        accessJti = jwtUtil.parse(token).getId();
        refreshJti = jwtUtil.parse(refresh).getId();
        userId = ((Number) result.get("userId")).longValue();

        String body = mvc.perform(get("/app/system:user:list").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.records").isArray())
                .andExpect(jsonPath("$.data.records[0].password").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertNotNull(body);
        assertFalse(body.contains("\"password\""), "响应里不应出现 password 字段");
        assertFalse(body.contains("$2a$") || body.contains("$2b$") || body.contains("$2y$"),
                "响应里不应出现 BCrypt 哈希");
    }
}
