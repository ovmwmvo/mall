package com.mallpro.security;

import com.mallpro.entity.MemberUser;
import com.mallpro.mapper.MemberUserMapper;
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
 * 【启动自检 · 双路判定（业主侧）】纯单测：A 路标记列 + B 路前 5 个账号兜底。
 */
class ForceChangePreflightTest {
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private MemberUserMapper mapper;
    private DefaultApplicationArguments args;

    @BeforeEach
    void setUp() {
        mapper = mock(MemberUserMapper.class);
        args = new DefaultApplicationArguments(new String[0]);
    }

    private MemberUser user(String password) {
        MemberUser u = new MemberUser();
        u.setPassword(password);
        return u;
    }

    @Test
    void flagHitShouldFailStartup() {
        when(mapper.selectCount(any())).thenReturn(1L);
        when(mapper.selectList(any())).thenReturn(List.of());
        ForceChangePreflight p = new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> p.run(args));
        assertTrue(e.getMessage().contains("member_user"));
    }

    @Test
    void seedAccountHitShouldFailStartup() {
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectList(any())).thenReturn(List.of(user(encoder.encode("123456"))));
        assertThrows(IllegalStateException.class, () ->
                new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false).run(args));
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
        when(mapper.selectList(any())).thenReturn(List.of(user(encoder.encode("Abc12345"))));
        assertDoesNotThrow(() ->
                new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false).run(args));
    }
}
