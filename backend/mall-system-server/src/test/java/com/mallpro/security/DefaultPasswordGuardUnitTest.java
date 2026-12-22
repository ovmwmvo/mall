package com.mallpro.security;

import com.mallpro.common.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 【默认口令守卫 · 纯单元测试】不启 Spring，直接 new，验证开关与三种判定口径。
 *
 * 开关关闭时所有判定恒 false（开发环境用种子口令照常跑），打开时：
 *   - 明文 123456 → isDefaultPassword=true
 *   - BCrypt(123456) → isDefaultHash=true（续期时从库里查到的是哈希）
 *   - 新口令不能还是 123456 / 长度不合规
 */
class DefaultPasswordGuardUnitTest {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Test
    void disabledGuardNeverFlagsAnything() {
        DefaultPasswordGuard guard = new DefaultPasswordGuard(false);
        assertFalse(guard.isEnabled());
        assertFalse(guard.isDefaultPassword("123456"));
        assertFalse(guard.isDefaultHash(encoder.encode("123456")));
        guard.validateNewPassword("123456");   // 不抛异常
        guard.validateNewPassword("1");
    }

    @Test
    void enabledGuardDetectsRawAndHash() {
        DefaultPasswordGuard guard = new DefaultPasswordGuard(true);
        assertTrue(guard.isEnabled());
        assertTrue(guard.isDefaultPassword("123456"));
        assertFalse(guard.isDefaultPassword("NewPass2026"));
        assertFalse(guard.isDefaultPassword(null));

        assertTrue(guard.isDefaultHash(encoder.encode("123456")));
        assertFalse(guard.isDefaultHash(encoder.encode("NewPass2026")));
        assertFalse(guard.isDefaultHash(null));
    }

    @Test
    void enabledGuardRejectsDefaultAndBadLengthAsNewPassword() {
        DefaultPasswordGuard guard = new DefaultPasswordGuard(true);
        guard.validateNewPassword("NewPass2026");   // 正常放行

        BizException def = assertThrows(BizException.class,
                () -> guard.validateNewPassword("123456"));
        assertEquals(400, def.getCode());
        assertEquals("新密码不能使用默认口令", def.getMessage());

        BizException shortOne = assertThrows(BizException.class,
                () -> guard.validateNewPassword("123"));
        assertEquals(400, shortOne.getCode());
        assertEquals("新密码长度需 6~50", shortOne.getMessage());
    }
}
