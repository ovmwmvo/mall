package com.mallpro.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 【M2 · 上线前配置收敛】生产密钥外置与开关自检（fail-fast），与 mall-server 同构。
 *
 * 差异：本服务是双数据源，密码取 spring.datasource.system.password（shared 与它同源同值），
 * 且 JWT 密钥必须与主服务逐字一致，否则签发方与校验方验签失败。
 * 详见 docs/上线前配置收敛与安全事件告警.md。
 */
@Slf4j
@Component
@Order(0)
public class SecretPreflight implements ApplicationRunner {

    private static final Set<String> WEAK = Set.of(
            "123456", "12345678", "password", "admin", "root",
            "nacos", "nacos123", "change-me", "changeme",
            "learn-dev-internal-token-change-me",
            "mall-pro-learn-secret-key-for-jwt-token-must-be-at-least-32-chars");

    private final boolean enabled;
    private final String jwtSecret;
    private final String internalToken;
    private final String dbPassword;
    private final boolean signEnabled;
    private final boolean cookieSecure;
    private final boolean forceChangeEnabled;
    private final String truststoreUrl;
    private final String truststorePassword;

    public SecretPreflight(
            @Value("${mall.security.prod-preflight.enabled:false}") boolean enabled,
            @Value("${mall.jwt.secret:}") String jwtSecret,
            @Value("${mall.internal.token:}") String internalToken,
            @Value("${spring.datasource.system.password:${MALL_SYSTEM_DB_PASSWORD:}}") String dbPassword,
            @Value("${mall.sign.enabled:false}") boolean signEnabled,
            @Value("${mall.refresh.cookie.secure:false}") boolean cookieSecure,
            @Value("${mall.password.force-change.enabled:false}") boolean forceChangeEnabled,
            @Value("${MALL_DB_TRUSTSTORE_URL:}") String truststoreUrl,
            @Value("${MALL_DB_TRUSTSTORE_PASSWORD:}") String truststorePassword) {
        this.enabled = enabled;
        this.jwtSecret = jwtSecret;
        this.internalToken = internalToken;
        this.dbPassword = dbPassword;
        this.signEnabled = signEnabled;
        this.cookieSecure = cookieSecure;
        this.forceChangeEnabled = forceChangeEnabled;
        this.truststoreUrl = truststoreUrl;
        this.truststorePassword = truststorePassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        List<String> problems = new ArrayList<>();
        checkSecret(problems, "mall.jwt.secret / MALL_JWT_SECRET", jwtSecret, 32);
        checkSecret(problems, "mall.internal.token / MALL_INTERNAL_TOKEN", internalToken, 16);
        checkNotWeak(problems, "spring.datasource.system.password / MALL_SYSTEM_DB_PASSWORD", dbPassword);
        if (!signEnabled) problems.add("mall.sign.enabled 必须为 true（MALL_SIGN_ENABLED=true）");
        if (!cookieSecure) problems.add("mall.refresh.cookie.secure 必须为 true（MALL_REFRESH_COOKIE_SECURE=true）");
        if (!forceChangeEnabled) problems.add("mall.password.force-change.enabled 必须为 true（MALL_FORCE_CHANGE_PASSWORD=true）");
        checkTruststore(problems, truststoreUrl, truststorePassword);

        if (!problems.isEmpty()) {
            throw new IllegalStateException("生产配置自检失败（prod profile），启动终止：\n  - "
                    + String.join("\n  - ", problems)
                    + "\n密钥应来自 .env.local 环境变量或 Nacos 配置中心，源码里只允许保留开发占位符。");
        }
        log.info("生产配置自检通过：密钥已外置且非默认弱值，签名/secure cookie/强制改密开关均已打开");
    }

    private static void checkSecret(List<String> problems, String key, String value, int minLength) {
        if (value == null || value.isBlank()) {
            problems.add(key + " 为空，必须由环境变量或 Nacos 注入");
        } else if (WEAK.contains(value)) {
            problems.add(key + " 仍是源码里的开发占位弱值，必须轮换");
        } else if (value.length() < minLength) {
            problems.add(key + " 长度不足 " + minLength);
        }
    }

    /** 【M3】prod 必须能定位到 truststore 且口令非弱；只报键名，不打印口令。 */
    private static void checkTruststore(List<String> problems, String url, String password) {
        if (url == null || url.isBlank()) {
            problems.add("MALL_DB_TRUSTSTORE_URL 为空，prod 必须注入（生成脚本 docs/deploy/generate-db-truststore.sh）");
        } else {
            try {
                Path p = Paths.get(URI.create(url));
                if (!Files.isRegularFile(p)) {
                    problems.add("MALL_DB_TRUSTSTORE_URL 指向的 truststore 文件不存在");
                }
            } catch (Exception e) {
                problems.add("MALL_DB_TRUSTSTORE_URL 不是合法的 file: URL");
            }
        }
        checkSecret(problems, "MALL_DB_TRUSTSTORE_PASSWORD", password, 10);
    }

    private static void checkNotWeak(List<String> problems, String key, String value) {
        if (value == null || value.isBlank()) {
            problems.add(key + " 为空，必须由环境变量或 Nacos 注入");
        } else if (WEAK.contains(value)) {
            problems.add(key + " 是默认弱口令，必须轮换");
        }
    }
}
