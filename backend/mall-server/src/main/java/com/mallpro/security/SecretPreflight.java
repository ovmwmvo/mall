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
 * 【M2 · 上线前配置收敛】生产密钥外置与开关自检（fail-fast）。
 *
 * 背景：application.yml 里的密钥都是有兜底默认值的开发占位符（为了 Nacos 挂了也能起），
 * 其中 JWT 兜底串长度 >= 32，是**真实可用的 HS256 密钥**。如果生产环境忘了注入
 * MALL_JWT_SECRET / 没建 Nacos dataId，服务会拿一个写死在源码里的公开密钥签发 token，
 * 任何人都能伪造 admin token——这比启动失败危险得多。
 *
 * 所以 prod profile 通过 application-prod.yml 打开 mall.security.prod-preflight.enabled=true，
 * 本类在启动期核对最终生效值（含 Nacos 覆盖后的值）：密钥非默认弱值、DB 口令非 123456、
 * 签名/secure cookie/强制改密三个开关全部打开。任何一项不满足直接抛异常终止启动。
 *
 * 只报键名和原因，**不打印任何密钥值**（日志本身也要能过脱敏审计）。
 * 与 system-server 的同类同构；见 docs/上线前配置收敛与安全事件告警.md。
 */
@Slf4j
@Component
@Order(0)
public class SecretPreflight implements ApplicationRunner {

    /** application.yml 里的开发兜底值，prod 下出现即判弱。与 check-secrets.ps1 的 knownWeak 保持一致。 */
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
            @Value("${spring.datasource.password:${MALL_DB_PASSWORD:}}") String dbPassword,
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
            return;   // 开发/测试默认不自检，不影响既有 177 个测试与本地裸跑
        }
        List<String> problems = new ArrayList<>();
        checkSecret(problems, "mall.jwt.secret / MALL_JWT_SECRET", jwtSecret, 32);
        checkSecret(problems, "mall.internal.token / MALL_INTERNAL_TOKEN", internalToken, 16);
        checkNotWeak(problems, "spring.datasource.password / MALL_DB_PASSWORD", dbPassword);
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
