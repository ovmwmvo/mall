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
 * 【启动自检 · fail-fast（业主侧）】纯单测，覆盖开关/豁免/无弱口令三条放行路与一条拒绝路。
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
    void weakPasswordWithGuardOffShouldFailStartup() {
        when(mapper.selectList(any())).thenReturn(List.of(user(encoder.encode("123456"))));
        ForceChangePreflight preflight = new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> preflight.run(args));
        assertTrue(e.getMessage().contains("member_user"));
        assertTrue(e.getMessage().contains("MALL_FORCE_CHANGE_PASSWORD"));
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
        when(mapper.selectList(any())).thenReturn(List.of(user(encoder.encode("Abc12345"))));
        assertDoesNotThrow(() ->
                new ForceChangePreflight(mapper, new DefaultPasswordGuard(false), false).run(args));
    }
}
