package com.mallpro.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

/**
 * 【token 撤销 · 四类 Redis 键】
 *
 *   1) 单 token 黑名单      jwt:blacklist:{jti} = 1                 TTL = token 剩余有效期
 *      登出（auth.logout / member.logout）时写入，只撤销这一张 token。
 *
 *   2) 用户级撤销时间点     jwt:revokeBefore:{userType}:{userId} = epoch 毫秒
 *      TTL = 最长 token 有效期 + 60s（等所有旧 token 自然过期后键自动消失）。
 *      「禁用 / 删除用户 / 重置密码」时写入当前时间（毫秒）。
 *      过滤器判断：token 的 iatMs < revokeBefore → 失效（严格小于：同毫秒新签发的 token 不误伤）。
 *
 *   3) 刷新令牌（双 token 轮换）
 *      jwt:refresh:{jti} = "{userType}:{userId}:{familyId}"    TTL = refresh 有效期（默认 7 天）
 *      一次性使用：每次 refresh 先 getAndDelete 消费旧 jti 再签新的一对（轮换），旧 refresh 复用即 401。
 *      jwt:refreshUser:{userType}:{userId}（SET of jti）用于 revokeAll 一键清空该用户全部 refresh。
 *
 *   4) 复用检测（reuse-detection）
 *      jwt:refreshUsed:{jti} = familyId                       TTL = refresh 有效期
 *        被消费过的 refresh 留痕：jwt:refresh:{jti} 已被 GETDEL，但这里还记得它「用过」。
 *      jwt:refreshFamily:{familyId}（SET of jti）              TTL = refresh 有效期 + 60s
 *        同一次登录轮换出来的整族 refresh（登录是族首，每次轮换续同一个 familyId）。
 *
 *      判定：refresh 请求进来，jwt:refresh:{jti} 已不存在，但 jwt:refreshUsed:{jti} 命中
 *        → 这张 refresh 曾被正常消费过，现在又出现 = 被窃/重放（或客户端没存住新令牌）。
 *        → 撤销整族 refresh（refreshFamily 里所有 jti）+ revokeAll 该用户全部会话（access 也失效），
 *          保守策略：令牌可能已泄露，宁可让用户重新登录一次。
 *      为什么需要 familyId：轮换后的新 refresh（还在有效期内）也属于同一族，
 *        只删被复用的那张旧票没用——攻击者手里的新票照样能用；整族撤销才是真的止损。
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
    private static final String REFRESH_USED_PREFIX = "jwt:refreshUsed:";
    private static final String REFRESH_FAMILY_PREFIX = "jwt:refreshFamily:";

    /** 老数据（value 没有 familyId，形如 "admin:2"）的占位族名：复用命中时只 revokeAll，不按族删。 */
    private static final String LEGACY_FAMILY = "legacy";

    /** 消费 refresh 的结果：成功 / 无效（过期、登出、撤销）/ 复用（已用过的票又出现）。 */
    public enum RefreshStatus { OK, INVALID, REUSED }

    /** consumeRefresh 的返回值：状态 + 这张 refresh 所属的令牌族（老数据可能为 null）。 */
    public static final class RefreshConsumeResult {
        private final RefreshStatus status;
        private final String familyId;

        public RefreshConsumeResult(RefreshStatus status, String familyId) {
            this.status = status;
            this.familyId = familyId;
        }

        public RefreshStatus getStatus() { return status; }
        public String getFamilyId() { return familyId; }
    }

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

    // ---------- 刷新令牌（双 token 轮换 + 复用检测） ----------

    /** 登录时保存刷新令牌：每次登录开一个新令牌族（familyId）。 */
    public void storeRefresh(String jti, String userType, Long userId, long ttlSeconds) {
        storeRefresh(jti, userType, userId, ttlSeconds, UUID.randomUUID().toString());
    }

    /**
     * 保存刷新令牌：jti → "userType:userId:familyId"，登记到用户级集合与令牌族集合。
     * 轮换时传入旧 refresh 的 familyId，保持「同一次登录的令牌链」在同一族里。
     */
    public void storeRefresh(String jti, String userType, Long userId, long ttlSeconds, String familyId) {
        if (jti == null || jti.isBlank() || userId == null || ttlSeconds <= 0) return;
        String type = normalizeUserType(userType);
        String family = (familyId == null || familyId.isBlank()) ? UUID.randomUUID().toString() : familyId;
        redis.opsForValue().set(REFRESH_PREFIX + jti, type + ":" + userId + ":" + family,
                Duration.ofSeconds(ttlSeconds));
        String setKey = refreshUserKey(type, userId);
        redis.opsForSet().add(setKey, jti);
        redis.expire(setKey, Duration.ofMillis(refreshExpirationMs + 60_000L));
        String familyKey = REFRESH_FAMILY_PREFIX + family;
        redis.opsForSet().add(familyKey, jti);
        redis.expire(familyKey, Duration.ofMillis(refreshExpirationMs + 60_000L));
    }

    /** 刷新令牌是否仍然有效（未被使用、未被撤销，且属于该用户）。只读，不消费。 */
    public boolean isRefreshActive(String jti, String userType, Long userId) {
        if (jti == null || jti.isBlank() || userId == null) return false;
        String v = redis.opsForValue().get(REFRESH_PREFIX + jti);
        String expected = normalizeUserType(userType) + ":" + userId;
        return v != null && (v.equals(expected) || v.startsWith(expected + ":"));
    }

    /**
     * 一次性消费刷新令牌（GETDEL + 校验归属 + 留痕 + 复用判定）。
     *
     * 返回三种结果：
     *   OK      —— 值命中且归属正确：GETDEL 已原子消费，同时写 jwt:refreshUsed:{jti} 留痕；
     *              调用方拿 familyId 续签同族的新 refresh。并发双刷只有一个请求能拿到值。
     *   REUSED  —— 值不存在，但 jwt:refreshUsed:{jti} 命中：这张票之前被消费过，现在又出现
     *              → 复用检测命中：撤销整族 + revokeAll 该用户（见 handleReuse）。
     *   INVALID —— 值不存在且没有使用留痕：过期 / 登出撤销 / 被 revokeAll / 伪造。
     */
    public RefreshConsumeResult consumeRefresh(String jti, String userType, Long userId) {
        if (jti == null || jti.isBlank() || userId == null) {
            return new RefreshConsumeResult(RefreshStatus.INVALID, null);
        }
        String type = normalizeUserType(userType);
        String expectedPrefix = type + ":" + userId;
        String v = redis.opsForValue().getAndDelete(REFRESH_PREFIX + jti);
        redis.opsForSet().remove(refreshUserKey(type, userId), jti);

        if (v != null) {
            if (!v.equals(expectedPrefix) && !v.startsWith(expectedPrefix + ":")) {
                return new RefreshConsumeResult(RefreshStatus.INVALID, null);
            }
            String familyId = v.length() > expectedPrefix.length() + 1
                    ? v.substring(expectedPrefix.length() + 1) : null;
            // 留痕：下一步如果这张 jti 再出现，就能识别出「用过的票被重放」
            redis.opsForValue().set(REFRESH_USED_PREFIX + jti,
                    familyId == null ? LEGACY_FAMILY : familyId, Duration.ofMillis(refreshExpirationMs));
            return new RefreshConsumeResult(RefreshStatus.OK, familyId);
        }

        String usedFamily = redis.opsForValue().get(REFRESH_USED_PREFIX + jti);
        if (usedFamily != null) {
            handleReuse(usedFamily, type, userId);
            return new RefreshConsumeResult(RefreshStatus.REUSED,
                    LEGACY_FAMILY.equals(usedFamily) ? null : usedFamily);
        }
        return new RefreshConsumeResult(RefreshStatus.INVALID, null);
    }

    /**
     * 只做「复用判定 + 响应」：给调用方在 isRefreshActive 预检失败时用（消费之前就发现是用过的票）。
     * @return true = 命中了复用检测（已撤销整族 + 全部会话）；false = 普通失效（过期/登出/撤销）
     */
    public boolean detectReuse(String jti, String userType, Long userId) {
        if (jti == null || jti.isBlank() || userId == null) return false;
        String usedFamily = redis.opsForValue().get(REFRESH_USED_PREFIX + jti);
        if (usedFamily == null) return false;
        handleReuse(usedFamily, normalizeUserType(userType), userId);
        return true;
    }

    /**
     * 复用检测命中后的止损动作（保守策略）：
     *   ① 撤销整族 refresh：同一次登录轮换出来的、仍在有效期内的新 refresh 全部作废；
     *   ② revokeAll：该用户全部会话下线（其它设备的 refresh 清空 + access 靠 revokeBefore 立即失效）。
     * 顺序：先按族删（含已用留痕），再 revokeAll 兜底清用户级索引。
     */
    private void handleReuse(String familyId, String userType, Long userId) {
        if (familyId != null && !LEGACY_FAMILY.equals(familyId)) {
            revokeFamily(familyId);
        }
        revokeAll(userType, userId);
    }

    /** 撤销一整个令牌族：族内所有 jti 的 refresh 键与 used 留痕一并删除，再删族集合。 */
    private void revokeFamily(String familyId) {
        String familyKey = REFRESH_FAMILY_PREFIX + familyId;
        Set<String> members = redis.opsForSet().members(familyKey);
        if (members != null) {
            for (String jti : members) {
                redis.delete(REFRESH_PREFIX + jti);
                redis.delete(REFRESH_USED_PREFIX + jti);
            }
        }
        redis.delete(familyKey);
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
        Set<String> jtis = redis.opsForSet().members(setKey);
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
