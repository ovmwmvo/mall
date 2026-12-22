package com.mallpro.security;

import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 【启动自检 · 双路判定】纯单测：mock Mapper，不启 Spring。
 * A 路 selectCount(weak_password=1)；B 路 selectList(种子账号) 逐个 BCrypt。
 * 覆盖：A 命中 / B 命中 / 开关开 / 开发豁免 / 双路都不命中。
 */
class ForceChangePreflightTest {
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private SysUserMapper mapper;
    private DefaultApplicationArguments args;

    @BeforeEach
    void setUp() {
        mapper = mock(SysUserMapper.class);
        args = new DefaultApplicationArguments(new String[0]);
    }

    private SysUser user(String username, String password) {
        SysUser u = new SysUser();
        u.setUsername(username);
        u.setPassword(password);
        return u;
    }

    @Test
    void flagHitShouldFailStartup() {
        when(mapper.selectCount(any())).thenReturn(1L);
        when(mapper.selectList(any())).thenReturn(List.of());
        ForceChangePreflight p = new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> p.run(args));
        assertTrue(e.getMessage().contains("启动失败"));
        assertTrue(e.getMessage().contains("MALL_FORCE_CHANGE_PASSWORD"));
    }

    @Test
    void seedAccountHitShouldFailStartup() {
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectList(any())).thenReturn(List.of(user("admin", encoder.encode("123456"))));
        ForceChangePreflight p = new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false);
        assertThrows(IllegalStateException.class, () -> p.run(args));
    }

    @Test
    void guardOnShouldSkipScan() {
        assertDoesNotThrow(() ->
                new ForceChangePreflight(mapper, new DefaultPasswordGuard(true), false).run(args));
    }

    @Test
    void devExemptionShouldSkipScan() {
        assertDoesNotThrow(() ->
                new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), true).run(args));
    }

    @Test
    void noWeakPasswordShouldPass() {
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectList(any())).thenReturn(List.of(user("admin", encoder.encode("StrongPass2026"))));
        assertDoesNotThrow(() ->
                new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false).run(args));
    }
}
