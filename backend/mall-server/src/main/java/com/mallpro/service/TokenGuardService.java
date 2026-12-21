package com.mallpro.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * 【token 撤销 · 两类 Redis 键】
 *
 *   1) 单 token 黑名单      jwt:blacklist:{jti} = 1                 TTL = token 剩余有效期
 *      登出（auth.logout / member.logout）时写入，只撤销这一张 token。
 *
 *   2) 用户级撤销时间点     jwt:revokeBefore:{userType}:{userId} = epoch 毫秒
 *      TTL = 最长 token 有效期 + 60s（等所有旧 token 自然过期后键自动消失）。
 *      「禁用 / 删除用户 / 重置密码」时写入当前时间（毫秒）。
 *      过滤器判断：token 的 iatMs < revokeBefore → 失效（严格小于：同毫秒新签发的 token 不误伤）。
 *      为什么用时间点而不是逐个黑名单：用户可能持有 N 张 token，服务端并不知道有哪些 jti；
 *      而 iat 在签发时就固定了，一个时间点就能覆盖该用户此前签发的全部 token。
 *
 * userType 归一：null / 空 → "admin"（后台用户），"member" → C 端业主。
 * 两类键都不需要手动清理：TTL 到点自动消失。
 */
@Service
public class TokenGuardService {

    private static final String BLACKLIST_PREFIX = "jwt:blacklist:";
    private static final String REVOKE_BEFORE_PREFIX = "jwt:revokeBefore:";

    private final StringRedisTemplate redis;

    /** 最长 token 有效期，用于给 revokeBefore 键定 TTL（默认 24h） */
    @Value("${mall.jwt.expiration-ms:86400000}")
    private long expirationMs;

    public TokenGuardService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 统一 userType 口径：登录签发的后台 token 没有 userType claim → 视为 admin */
    public static String normalizeUserType(String userType) {
        return (userType == null || userType.isBlank()) ? "admin" : userType;
    }

    /** 把单个 token 拉黑（登出）。ttlSeconds <= 0 表示已过期，无需写入。 */
    public void blacklist(String jti, long ttlSeconds) {
        if (jti == null || jti.isBlank() || ttlSeconds <= 0) return;
        redis.opsForValue().set(BLACKLIST_PREFIX + jti, "1", Duration.ofSeconds(ttlSeconds));
    }

    public boolean isBlacklisted(String jti) {
        if (jti == null || jti.isBlank()) return false;
        return Boolean.TRUE.equals(redis.hasKey(BLACKLIST_PREFIX + jti));
    }

    /** 撤销某用户此刻之前签发的全部 token：禁用 / 删除 / 重置密码时调用。 */
    public void revokeAll(String userType, Long userId) {
        if (userId == null) return;
        long now = System.currentTimeMillis();
        redis.opsForValue().set(revokeKey(userType, userId), String.valueOf(now),
                Duration.ofMillis(expirationMs + 60_000L));
    }

    public Long revokeBefore(String userType, Long userId) {
        if (userId == null) return null;
        String v = redis.opsForValue().get(revokeKey(userType, userId));
        if (v == null) return null;
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** token 的签发时间早于撤销时间点（毫秒）→ 已失效。iatMs 为 null 时不误杀。 */
    public boolean isRevoked(String userType, Long userId, Long issuedAtMs) {
        if (issuedAtMs == null) return false;
        Long before = revokeBefore(userType, userId);
        return before != null && issuedAtMs < before;
    }

    private String revokeKey(String userType, Long userId) {
        return REVOKE_BEFORE_PREFIX + normalizeUserType(userType) + ":" + userId;
    }
}
