package com.mallpro.service;

import com.mallpro.common.BizException;
import com.mallpro.entity.SeckillActivity;
import com.mallpro.mapper.SeckillActivityMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.util.Arrays;
import java.util.List;

/**
 * 【第6期 D1/D3 · 秒杀服务】★ 你填方法体
 *
 * 职责：封装 Redis 秒杀操作——加载 Lua 脚本、预热库存、执行预减，
 * 以及 D3 新增的"消息发送失败时回补库存"。
 * 命令层（SeckillCmd）只管参数校验和调这个 Service。
 *
 * 四个方法：
 *   ① initScript() —— @PostConstruct 加载两个 Lua 脚本到 DefaultRedisScript 字段
 *   ② warmUp(Long spuId) —— 库存预热：把 MySQL 的活动库存写进 Redis
 *   ③ trySeckill(Long spuId, Long userId) —— 核心：执行 Lua 脚本，返回 1/0/-1
 *   ④ compensate(Long spuId, Long userId) —— D3 新增：发消息失败后回补库存和幂等集合
 */
@Service
public class SeckillService {

    public static final String STOCK_KEY_PREFIX = "seckill:stock:";
    public static final String USERS_KEY_PREFIX = "seckill:users:";

    private final StringRedisTemplate redisTemplate;
    private final SeckillActivityMapper activityMapper;

    private DefaultRedisScript<Long> script;
    private DefaultRedisScript<Long> compensateScript;

    public SeckillService(StringRedisTemplate redisTemplate, SeckillActivityMapper activityMapper) {
        this.redisTemplate = redisTemplate;
        this.activityMapper = activityMapper;
    }

    // TODO: ① 写 initScript（@PostConstruct）
    @PostConstruct
    public void initScript(){
        script = loadScript("seckill.lua");
        compensateScript = loadScript("seckill_compensate.lua");
    }

    private DefaultRedisScript<Long> loadScript(String fileName) {
        DefaultRedisScript<Long> result = new DefaultRedisScript<>();
        result.setScriptSource(new ResourceScriptSource(new ClassPathResource(fileName)));
        result.setResultType(Long.class);
        return result;
    }

    // TODO: ② 写 warmUp
    public void warmUp(Long spuId){
        SeckillActivity act = activityMapper.findBySpuId(spuId);
        if(act==null)throw new BizException("秒杀活动不存在");
        redisTemplate.opsForValue().set(STOCK_KEY_PREFIX + spuId,
                String.valueOf(act.getTotalStock()));
        // 预热 = 新一轮活动开始：必须同时清空上一轮的幂等集合，
        // 否则 stock + 已抢人数 会大于 totalStock，对账误报超卖，
        // 上一轮抢过的用户也无法在新一轮参与。
        redisTemplate.delete(USERS_KEY_PREFIX + spuId);
    }

    // TODO: ③ 写 trySeckill
    public Long trySeckill(Long spuId, Long userId){
        List<String> keys = Arrays.asList(
                STOCK_KEY_PREFIX + spuId,      // KEYS[1] 库存
                USERS_KEY_PREFIX + spuId);     // KEYS[2] 已抢用户集合
        return redisTemplate.execute(script,keys,String.valueOf(userId));
    }

    /**
     * D3 新增：消息投递失败后的补偿。
     * INCR 库存 + SREM 用户在一个 Lua 脚本里完成，和预减脚本一样是原子操作。
     *
     * 【为什么不在 catch 里直接 incr/srem 两条命令】
     *   两条命令中间进程崩了，库存还了但用户还在幂等集合里 —— 还是少卖。
     *   放进 Lua 才能保证"要么都做，要么都不做"。
     *
     * 【这个补偿的边界】
     *   如果 XADD 实际成功、只是 Java 侧没收到响应（超时），补偿会把库存还回去，
     *   而消费端仍会建单 —— 造成多卖。这是典型的"双写不一致"。
     *   D4 的对账任务会定时发现并修复这种不一致，这里先保证"不静默少卖"。
     */
    public void compensate(Long spuId, Long userId){
        List<String> keys = Arrays.asList(
                STOCK_KEY_PREFIX + spuId,
                USERS_KEY_PREFIX + spuId);
        redisTemplate.execute(compensateScript, keys, String.valueOf(userId));
    }
}
