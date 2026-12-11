package com.mallpro.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * 【登录防爆破 · P2-5】登录失败计数 + 临时锁定。
 *
 * 机制（两个 Redis key）：
 *   login:fail:{dimension}:{account}  —— 失败计数，第一次失败时设 TTL，窗口内累加
 *   login:lock:{dimension}:{account}  —— 锁定标记，达到阈值后写入，带独立 TTL
 *
 * 状态机：
 *   正常 --密码错--> 计数 1..N-1 --第 N 次失败--> 锁定 X 分钟 --到期(TTL 自动删)--> 正常
 *   任意阶段登录成功 --> clear() 立即清零
 *
 * 为什么不用现成的 RateLimitService（令牌桶）：
 *   令牌桶防的是"单位时间内刷多少次接口"，无法表达"连续猜错 N 次就锁"——
 *   后者要的是失败计数，且成功要能清零。两者机制不同，不混用。
 *
 * 维度：按账号锁（dimension + account 组成 key）。C 端用 tenantId:username，
 *   因为同一手机号在不同小区是不同业主。IP 维度暂不做——AppController 没把
 *   HttpServletRequest 传进命令，且账号维度已能防"猜某一个账号"。
 *
 * 为什么不用 Lua：INCR + EXPIRE 两步在这个场景足够——即使极端并发下
 * EXPIRE 没设上导致计数不过期，clear() 和锁定 key 的 TTL 仍兜底，
 * 教学项目不引入额外复杂度。生产建议改成 Lua 保证原子。
 */
@Service
public class LoginGuardService {

    private static final String FAIL_KEY = "login:fail:";
    private static final String LOCK_KEY = "login:lock:";

    private final StringRedisTemplate redis;

    /** 连续失败达到此次数即锁定。 */
    @Value("${mall.login.max-failures:5}")
    private int maxFailures;

    /** 锁定时长（分钟）。 */
    @Value("${mall.login.lock-minutes:5}")
    private long lockMinutes;

    /** 失败计数的窗口（分钟）：超过这个时间没再失败，计数自动过期清零。 */
    @Value("${mall.login.fail-window-minutes:10}")
    private long failWindowMinutes;

    public LoginGuardService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 构造带维度的 key：如 login:fail:member:1:13800138000 */
    private String key(String prefix, String dimension, String account) {
        return prefix + dimension + ":" + account;
    }

    /**
     * 检查账号是否处于锁定状态。
     * @return 剩余锁定秒数，0 表示未锁定。
     */
    public long lockedSeconds(String dimension, String account) {
        String v = redis.opsForValue().get(key(LOCK_KEY, dimension, account));
        if (v == null) return 0;
        Long ttl = redis.getExpire(key(LOCK_KEY, dimension, account));
        return ttl == null || ttl <= 0 ? 0 : ttl;
    }

    /**
     * 记录一次登录失败。达到阈值时写入锁定 key，并清掉计数 key。
     * @return 是否因本次失败触发了锁定。
     */
    public boolean recordFailure(String dimension, String account) {
        String failKey = key(FAIL_KEY, dimension, account);
        Long count = redis.opsForValue().increment(failKey);
        // 第一次失败时给计数 key 设窗口 TTL；后续失败不重置，保证是"窗口内累计"。
        if (count != null && count == 1L) {
            redis.expire(failKey, Duration.ofMinutes(failWindowMinutes));
        }
        if (count != null && count >= maxFailures) {
            redis.opsForValue().set(key(LOCK_KEY, dimension, account), "1",
                    Duration.ofMinutes(lockMinutes));
            redis.delete(failKey);   // 锁定期间不再累加，解锁后从 0 开始
            return true;
        }
        return false;
    }

    /** 登录成功：清零失败计数并解除锁定。 */
    public void clear(String dimension, String account) {
        redis.delete(key(FAIL_KEY, dimension, account));
        redis.delete(key(LOCK_KEY, dimension, account));
    }

    /** 供测试/展示：当前失败次数。 */
    public long failureCount(String dimension, String account) {
        String v = redis.opsForValue().get(key(FAIL_KEY, dimension, account));
        if (v == null) return 0;
        try { return Long.parseLong(v); } catch (NumberFormatException e) { return 0; }
    }
}
