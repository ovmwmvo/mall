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
 * 【启动自检 · fail-fast】纯单测：mock Mapper，不启 Spring。
 * 四个分支：开关关+有弱口令→拒启动；开关开→放行；开发豁免→放行；无弱口令→放行。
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

    private SysUser user(String password) {
        SysUser u = new SysUser();
        u.setPassword(password);
        return u;
    }

    @Test
    void weakPasswordWithGuardOffShouldFailStartup() {
        when(mapper.selectList(any())).thenReturn(List.of(user(encoder.encode("123456"))));
        ForceChangePreflight preflight = new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> preflight.run(args));
        assertTrue(e.getMessage().contains("启动失败"));
        assertTrue(e.getMessage().contains("MALL_FORCE_CHANGE_PASSWORD"));
        assertTrue(e.getMessage().contains("MALL_ALLOW_DEV_WEAK_PASSWORD"));
    }

    @Test
    void guardOnShouldSkipScan() {
        ForceChangePreflight preflight = new ForceChangePreflight(mapper, new DefaultPasswordGuard(true), false);
        assertDoesNotThrow(() -> preflight.run(args));
    }

    @Test
    void devExemptionShouldSkipScan() {
        ForceChangePreflight preflight = new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), true);
        assertDoesNotThrow(() -> preflight.run(args));
    }

    @Test
    void noWeakPasswordShouldPass() {
        when(mapper.selectList(any())).thenReturn(List.of(user(encoder.encode("StrongPass2026"))));
        ForceChangePreflight preflight = new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false);
        assertDoesNotThrow(() -> preflight.run(args));
    }
}
