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
 *   3) 刷新令牌        jwt:refresh:{jti} = "{userType}:{userId}"     TTL = refresh 有效期（默认 7 天）
 *      一次性使用：每次 refresh 先 getAndDelete 消费旧 jti 再签新的一对（轮换），旧 refresh 复用即 401。
 *      用户级索引 jwt:refreshUser:{userType}:{userId}（SET of jti）用于 revokeAll 一键清空该用户全部 refresh：
 *      禁用/删除/重置密码/权限变更后，refresh 也失效，必须重新登录。
 *
 * userType 归一：null / 空 → "admin"（后台用户），"member" → C 端业主。
 * 这些键都不需要手动清理：TTL 到点自动消失。
 */
@Service
public class TokenGuardService {

    private static final String BLACKLIST_PREFIX = "jwt:blacklist:";
    private static final String REVOKE_BEFORE_PREFIX = "jwt:revokeBefore:";
    private static final String REFRESH_PREFIX = "jwt:refresh:";
    private static final String REFRESH_USER_PREFIX = "jwt:refreshUser:";

    private final StringRedisTemplate redis;

    /** 最长 access token 有效期，用于给 revokeBefore 键定 TTL（默认 30 分钟，与 yml 一致） */
    @Value("${mall.jwt.expiration-ms:1800000}")
    private long expirationMs;

    /** refresh token 有效期（默认 7 天），给 refresh 相关键定 TTL */
    @Value("${mall.jwt.refresh-expiration-ms:604800000}")
    private long refreshExpirationMs;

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

    /** 撤销某用户此刻之前签发的全部 token：禁用 / 删除 / 重置密码 / 权限变更时调用。 */
    public void revokeAll(String userType, Long userId) {
        if (userId == null) return;
        long now = System.currentTimeMillis();
        redis.opsForValue().set(revokeKey(userType, userId), String.valueOf(now),
                Duration.ofMillis(expirationMs + 60_000L));
        // refresh 令牌也一起清掉：否则 access 过期后还能靠旧 refresh 续出新 access
        revokeAllRefresh(userType, userId);
    }

    // ---------- 刷新令牌（双 token 轮换） ----------

    /** 保存刷新令牌：jti → "userType:userId"，并登记到用户级集合（供一键撤销）。 */
    public void storeRefresh(String jti, String userType, Long userId, long ttlSeconds) {
        if (jti == null || jti.isBlank() || userId == null || ttlSeconds <= 0) return;
        String type = normalizeUserType(userType);
        redis.opsForValue().set(REFRESH_PREFIX + jti, type + ":" + userId, Duration.ofSeconds(ttlSeconds));
        String setKey = refreshUserKey(type, userId);
        redis.opsForSet().add(setKey, jti);
        redis.expire(setKey, Duration.ofMillis(refreshExpirationMs + 60_000L));
    }

    /** 刷新令牌是否仍然有效（未被使用、未被撤销，且属于该用户）。只读，不消费。 */
    public boolean isRefreshActive(String jti, String userType, Long userId) {
        if (jti == null || jti.isBlank() || userId == null) return false;
        String v = redis.opsForValue().get(REFRESH_PREFIX + jti);
        return (normalizeUserType(userType) + ":" + userId).equals(v);
    }

    /**
     * 一次性消费刷新令牌（GETDEL + 校验归属）。
     * 并发下两个请求同时拿同一张 refresh，只有一个能 GETDEL 到值，另一个为 null → 401，
     * 天然防「同一 refresh 双刷」。消费后才签新的一对（轮换）。
     */
    public boolean consumeRefresh(String jti, String userType, Long userId) {
        if (jti == null || jti.isBlank() || userId == null) return false;
        String type = normalizeUserType(userType);
        String v = redis.opsForValue().getAndDelete(REFRESH_PREFIX + jti);
        redis.opsForSet().remove(refreshUserKey(type, userId), jti);
        return (type + ":" + userId).equals(v);
    }

    /** 撤销单张刷新令牌（登出时带 refreshToken 用）。 */
    public void revokeRefresh(String jti, String userType, Long userId) {
        if (jti == null || jti.isBlank()) return;
        redis.delete(REFRESH_PREFIX + jti);
        if (userId != null) {
            redis.opsForSet().remove(refreshUserKey(normalizeUserType(userType), userId), jti);
        }
    }

    /** 撤销某用户全部刷新令牌（revokeAll 内部调用；登出没带 refreshToken 时也用它兜底）。 */
    public void revokeAllRefresh(String userType, Long userId) {
        if (userId == null) return;
        String setKey = refreshUserKey(normalizeUserType(userType), userId);
        java.util.Set<String> jtis = redis.opsForSet().members(setKey);
        if (jtis != null) {
            for (String jti : jtis) redis.delete(REFRESH_PREFIX + jti);
        }
        redis.delete(setKey);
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

    private String refreshUserKey(String userType, Long userId) {
        return REFRESH_USER_PREFIX + userType + ":" + userId;
    }
}
