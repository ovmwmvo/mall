package com.mallpro.cmd.seckill;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SeckillActivity;
import com.mallpro.mapper.SeckillActivityMapper;
import com.mallpro.security.UserContext;
import com.mallpro.service.SeckillService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 【第6期 D5 · 秒杀活动详情】
 *
 * 前端秒杀页需要知道：活动什么时候开始/结束、秒杀价、总库存、还剩多少、
 * 当前用户是否已经抢过（用来禁用按钮）。这些信息后端一次给齐。
 *
 * 剩余库存取 Redis 而不是 MySQL 的 total_stock——真正决定"还能不能抢"的是 Redis。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SECKILL_ACTIVITY)
public class SeckillActivityDetailCmd extends BaseCmd {

    private final SeckillActivityMapper activityMapper;
    private final StringRedisTemplate redisTemplate;

    public SeckillActivityDetailCmd(SeckillActivityMapper activityMapper,
                                    StringRedisTemplate redisTemplate) {
        this.activityMapper = activityMapper;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLong(params, "spuId");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Long spuId = Long.valueOf(params.get("spuId"));
        SeckillActivity activity = activityMapper.findBySpuId(spuId);
        if (activity == null) {
            throw new com.mallpro.common.BizException("秒杀活动不存在");
        }

        String stock = redisTemplate.opsForValue().get(SeckillService.STOCK_KEY_PREFIX + spuId);
        int remaining = 0;
        if (stock != null) {
            try {
                remaining = Integer.parseInt(stock);
            } catch (NumberFormatException ignored) {
                remaining = 0;
            }
        }

        Long userId = UserContext.getUserId();
        boolean joined = userId != null && Boolean.TRUE.equals(redisTemplate.opsForSet()
                .isMember(SeckillService.USERS_KEY_PREFIX + spuId, String.valueOf(userId)));

        Map<String, Object> result = new HashMap<>();
        result.put("spuId", spuId);
        result.put("seckillPrice", activity.getSeckillPrice());
        result.put("totalStock", activity.getTotalStock());
        result.put("remainingStock", remaining);
        result.put("startTime", activity.getStartTime());
        result.put("endTime", activity.getEndTime());
        result.put("status", activity.getStatus());
        result.put("joined", joined);
        return result;
    }
}
