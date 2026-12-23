package com.mallpro.service;

import com.mallpro.common.BizException;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * 【第6期 D2 · 令牌桶限流服务】★ 你填方法体
 *
 * 和 SeckillService 同款套路：加载 Lua 脚本 + 调 redisTemplate.execute。
 * 两个方法：
 *   ① initScript() —— @PostConstruct 加载 ratelimit.lua 到 DefaultRedisScript<Long>
 *      （照 SeckillService.initScript() 抄，改文件名）
 *
 *   ② tryAcquire(String key, int capacity, double rate) —— 尝试取一个令牌
 *        List<String> keys = Collections.singletonList(key);
 *        long now = System.currentTimeMillis();
 *        return redisTemplate.execute(script, keys,
 *            String.valueOf(capacity), String.valueOf(rate), String.valueOf(now));
 *      返回 Long：1 放行 / 0 限流
 *
 * 【为什么限流放在 Service 而不是 Cmd】
 *   限流是通用能力——秒杀要限流，登录也要限流（防暴力破解），
 *   短信发送也要限流。放 Service 里各处都能复用。
 *
 * 【参数怎么定】
 *   capacity = 10, rate = 2/秒  → 平时每秒放行 2 个，突发最多 10 个
 *   压测时为了看出效果可以用更小的 capacity（如 5）和 rate（如 1）
 */
@Service
public class RateLimitService {

    private final StringRedisTemplate redisTemplate;

    private DefaultRedisScript<Long> script;

    public RateLimitService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    // TODO: ① 写 initScript（@PostConstruct）

    @PostConstruct
    public void initScript(){
        script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(new ClassPathResource("ratelimit.lua")));
        script.setResultType(Long.class);

    }
    /** 旧签名（秒杀等既有调用方）：桶空闲 TTL 默认 3600s。 */
    public Long tryAcquire(String key, int capacity,double rate){
        return tryAcquire(key, capacity, rate, 3600L);
    }

    /** 【2026-12-23 用户维度限流】带桶 TTL 的重载，防冷 key 常驻 Redis。 */
    public Long tryAcquire(String key, int capacity, double rate, long ttlSeconds){
        List<String> keys = Collections.singletonList(key);
        long now = System.currentTimeMillis();
        return redisTemplate.execute(script, keys,
                String.valueOf(capacity), String.valueOf(rate), String.valueOf(now), String.valueOf(ttlSeconds));
    }
}
