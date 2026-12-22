package com.mallpro.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * 【改密接口防爆破】按 userId 记旧密码失败次数，阈值 3 次临时锁定。
 *
 * 为什么需要：强制改密闸门下，受限 token 只能调 changePassword/logout/whoami/refresh，
 * 攻击者若拿到别人的受限 token，可无限试 oldPassword——LoginGuardService 只接在
 * 登录命令上，改密命令不记失败次数（见 AuthChangePasswordCmd 注释）。这里补上。
 *
 * 两个 Redis key（与 LoginGuardService 同构，前缀区分）：
 *   changePwd:fail:{userType}:{userId} —— 窗口内失败计数，首次失败设 TTL
 *   changePwd:lock:{userType}:{userId} —— 达阈值写入，带独立 TTL
 *
 * 成功改密后 clear() 清零；改密成功还会 revokeAll 让旧令牌全失效，双保险。
 */
@Service
public class ChangePasswordGuardService {
    private static final String FAIL_KEY = "changePwd:fail:";
    private static final String LOCK_KEY = "changePwd:lock:";

    private final StringRedisTemplate redis;

    /** 连续失败达到此次数即锁定，默认 3（最小可用阈值）。 */
    @Value("${mall.password.change.max-failures:3}")
    private int maxFailures = 3;

    /** 锁定时长（分钟）。 */
    @Value("${mall.password.change.lock-minutes:5}")
    private long lockMinutes = 5;

    /** 失败计数窗口（分钟）。 */
    @Value("${mall.password.change.fail-window-minutes:10}")
    private long failWindowMinutes = 10;

    public ChangePasswordGuardService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    private String key(String prefix, String userType, Long userId) {
        return prefix + userType + ":" + userId;
    }

    /** 剩余锁定秒数，0 表示未锁定。 */
    public long lockedSeconds(String userType, Long userId) {
        String lockKey = key(LOCK_KEY, userType, userId);
        String v = redis.opsForValue().get(lockKey);
        if (v == null) return 0;
        Long ttl = redis.getExpire(lockKey);
        return ttl == null || ttl <= 0 ? 0 : ttl;
    }

    /** 记一次旧密码失败；达阈值写锁定 key 并清计数。返回是否触发锁定。 */
    public boolean recordFailure(String userType, Long userId) {
        String failKey = key(FAIL_KEY, userType, userId);
        Long count = redis.opsForValue().increment(failKey);
        if (count != null && count == 1L) {
            redis.expire(failKey, Duration.ofMinutes(failWindowMinutes));
        }
        if (count != null && count >= maxFailures) {
            redis.opsForValue().set(key(LOCK_KEY, userType, userId), "1",
                    Duration.ofMinutes(lockMinutes));
            redis.delete(failKey);
            return true;
        }
        return false;
    }

    /** 改密成功：清零计数与锁定。 */
    public void clear(String userType, Long userId) {
        redis.delete(key(FAIL_KEY, userType, userId));
        redis.delete(key(LOCK_KEY, userType, userId));
    }

    /** 供测试/展示。 */
    public long failureCount(String userType, Long userId) {
        String v = redis.opsForValue().get(key(FAIL_KEY, userType, userId));
        if (v == null) return 0;
        try { return Long.parseLong(v); } catch (NumberFormatException e) { return 0; }
    }
}
