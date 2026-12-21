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
 * 维度：三种
 *   ① 账号维度：dimension=admin / member（C 端用 tenantId:username，同一手机号不同小区是不同业主）
 *      → 连续失败 max-failures 次锁 lock-minutes 分钟；登录成功清零。
 *   ② IP 失败维度：dimension=ip，account=客户端 IP（ClientIpContext 提供）
 *      → 同一 IP 在窗口内累计失败 ip-max-failures 次 → 封禁该 IP lock-minutes 分钟。
 *      防「每个账号只猜 2 次、换号继续」的分布式撞库（账号维度锁不住它）。
 *      **成功不清零**：否则攻击者拿一个自己的正常账号登录一次就洗白了 IP 计数。
 *   ③ IP 速率维度：login:ipRate:{ip} 固定 1 分钟窗口计数（每次登录请求都计，含成功）
 *      → 超过 ip-limit-per-minute 次/分钟直接 429，挡高频请求把 BCrypt 打满（每次比对很贵）。
 *   ④ 验证码发图维度：login:captchaRate:{ip} 固定 1 分钟窗口计数（每次获取验证码都计）
 *      → 超过 captcha-limit-per-minute 次/分钟 429。验证码接口匿名可调且每次写一个 Redis 键，
 *      不限频可被拿来刷 Redis 内存 / 换验证码穷举；阈值比登录宽松（前端失败换图 + 重新进登录页都会取）。
 *
 * 为什么不用 Lua：INCR + EXPIRE 两步在这个场景足够——即使极端并发下
 * EXPIRE 没设上导致计数不过期，clear() 和锁定 key 的 TTL 仍兜底，
 * 教学项目不引入额外复杂度。生产建议改成 Lua 保证原子。
 */
@Service
public class LoginGuardService {

    private static final String FAIL_KEY = "login:fail:";
    private static final String LOCK_KEY = "login:lock:";
    private static final String IP_RATE_KEY = "login:ipRate:";
    private static final String CAPTCHA_RATE_KEY = "login:captchaRate:";

    private final StringRedisTemplate redis;

    /** 连续失败达到此次数即锁定。 */
    @Value("${mall.login.max-failures:5}")
    private int maxFailures = 5;

    /** 锁定时长（分钟）。 */
    @Value("${mall.login.lock-minutes:5}")
    private long lockMinutes = 5;

    /** 失败计数的窗口（分钟）：超过这个时间没再失败，计数自动过期清零。 */
    @Value("${mall.login.fail-window-minutes:10}")
    private long failWindowMinutes = 10;

    /** IP 维度：每分钟最多登录请求数（成功失败都计），默认 30。 */
    @Value("${mall.login.ip-limit-per-minute:30}")
    private int ipLimitPerMinute = 30;

    /** IP 维度：窗口内累计失败上限，达到后封禁该 IP（与账号维度共用 lock-minutes）。 */
    @Value("${mall.login.ip-max-failures:15}")
    private int ipMaxFailures = 15;

    /** IP 维度：每分钟最多获取验证码次数（auth.captcha / member.captcha），默认 60。 */
    @Value("${mall.login.captcha-limit-per-minute:60}")
    private int captchaLimitPerMinute = 60;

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
        if (count != null && count >= limitOf(dimension)) {
            redis.opsForValue().set(key(LOCK_KEY, dimension, account), "1",
                    Duration.ofMinutes(lockMinutes));
            redis.delete(failKey);   // 锁定期间不再累加，解锁后从 0 开始
            return true;
        }
        return false;
    }

    /** 失败阈值按维度取：IP 维度上限更高（默认 15），账号维度（默认 5）。 */
    private int limitOf(String dimension) {
        return "ip".equals(dimension) ? ipMaxFailures : maxFailures;
    }

    /**
     * 【IP 速率维度】固定 1 分钟窗口：每个登录请求（成功/失败都算）INCR +1，超过上限返回 false。
     * 放在登录命令最前面：限流不通过就不查库、不比对 BCrypt（省算力）。
     * ip 为 null/空（单元测试直接调 Cmd、无 HTTP 上下文）时直接放行。
     */
    public boolean tryAcquireIp(String ip) {
        if (ip == null || ip.isBlank()) return true;
        String rateKey = IP_RATE_KEY + ip;
        Long count = redis.opsForValue().increment(rateKey);
        if (count != null && count == 1L) {
            redis.expire(rateKey, Duration.ofMinutes(1));
        }
        return count == null || count <= ipLimitPerMinute;
    }

    /** 登录成功：清零失败计数并解除锁定。 */
    public void clear(String dimension, String account) {
        redis.delete(key(FAIL_KEY, dimension, account));
        redis.delete(key(LOCK_KEY, dimension, account));
    }

    /**
     * 【验证码发图维度】固定 1 分钟窗口：每次获取验证码 INCR +1，超过上限返回 false。
     * 与 tryAcquireIp 分开计数（验证码获取不该消耗登录尝试的额度）。
     * ip 为 null/空（单元测试直接调 Cmd）时放行。
     */
    public boolean tryAcquireCaptcha(String ip) {
        if (ip == null || ip.isBlank()) return true;
        String rateKey = CAPTCHA_RATE_KEY + ip;
        Long count = redis.opsForValue().increment(rateKey);
        if (count != null && count == 1L) {
            redis.expire(rateKey, Duration.ofMinutes(1));
        }
        return count == null || count <= captchaLimitPerMinute;
    }

    /** 供测试/展示：当前失败次数。 */
    public long failureCount(String dimension, String account) {
        String v = redis.opsForValue().get(key(FAIL_KEY, dimension, account));
        if (v == null) return 0;
        try { return Long.parseLong(v); } catch (NumberFormatException e) { return 0; }
    }
}
