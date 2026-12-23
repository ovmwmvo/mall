package com.mallpro.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 【M2】生产密钥 fail-fast 自检；直接构造，不启 Spring 上下文、不连 Nacos/DB。 */
class SecretPreflightTest {

    private static final String STRONG_JWT = "aB3dE5fG7hI9jK1lM3nO5pQ7rS9tU1vW3xY5zA7bC9dE";
    private static final String STRONG_TOKEN = "In7ernal-Token-R0tated-2026";
    private static final String STRONG_DB = "Db-P@ssw0rd-Rotated-2026";
    private static final String TS_PASS = "Truststore-P@ss-2026-M3";

    @TempDir Path tempDir;

    private String validTsUrl() throws IOException {
        Path f = tempDir.resolve("mysql-truststore.p12");
        Files.writeString(f, "dummy");
        return f.toUri().toString();
    }

    private static SecretPreflight preflight(boolean enabled, String jwt, String token, String db,
                                            boolean sign, boolean cookie, boolean force,
                                            String tsUrl, String tsPass) {
        return new SecretPreflight(enabled, jwt, token, db, sign, cookie, force, tsUrl, tsPass);
    }

    @Test
    void 开发模式不自检不影响裸跑() {
        SecretPreflight p = preflight(false,
                "mall-pro-learn-secret-key-for-jwt-token-must-be-at-least-32-chars",
                "learn-dev-internal-token-change-me", "123456", false, false, false, "", "");
        assertDoesNotThrow(() -> p.run(null));
    }

    @Test
    void 生产强密钥且开关全开时通过() throws IOException {
        SecretPreflight p = preflight(true, STRONG_JWT, STRONG_TOKEN, STRONG_DB, true, true, true, validTsUrl(), TS_PASS);
        assertDoesNotThrow(() -> p.run(null));
    }

    @Test
    void 生产沿用源码占位密钥时终止启动且列出全部问题() {
        SecretPreflight p = preflight(true,
                "mall-pro-learn-secret-key-for-jwt-token-must-be-at-least-32-chars",
                "learn-dev-internal-token-change-me", "123456", false, false, false, "", "");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> p.run(null));
        String msg = e.getMessage();
        assertTrue(msg.contains("mall.jwt.secret"));
        assertTrue(msg.contains("mall.internal.token"));
        assertTrue(msg.contains("spring.datasource.password"));
        assertTrue(msg.contains("mall.sign.enabled"));
        assertTrue(msg.contains("mall.refresh.cookie.secure"));
        assertTrue(msg.contains("mall.password.force-change.enabled"));
        // 关键：错误信息不回显任何密钥值
        assertFalse(msg.contains(STRONG_JWT));
        assertFalse(msg.contains("learn-dev-internal-token-change-me"));
        assertTrue(msg.contains("MALL_DB_TRUSTSTORE_URL"));
    }

    @Test
    void 密钥为空或过短同样拦截() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> preflight(true, "", "", "", true, true, true, "", "").run(null));
        assertTrue(e.getMessage().contains("为空"));
        IllegalStateException e2 = assertThrows(IllegalStateException.class,
                () -> preflight(true, "short", STRONG_TOKEN, STRONG_DB, true, true, true, "", "").run(null));
        assertTrue(e2.getMessage().contains("长度不足 32"));
    }

    @Test
    void 生产缺truststore时终止启动() throws IOException {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> preflight(true, STRONG_JWT, STRONG_TOKEN, STRONG_DB, true, true, true, "", "").run(null));
        assertTrue(e.getMessage().contains("MALL_DB_TRUSTSTORE_URL"));
        assertFalse(e.getMessage().contains(TS_PASS));
    }
}
