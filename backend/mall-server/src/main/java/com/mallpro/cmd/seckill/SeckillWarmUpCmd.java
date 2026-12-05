package com.mallpro.cmd.seckill;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.service.SeckillService;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【第6期 D1 · 库存预热】
 *
 * 任务：调用 SeckillService.warmUp() 把活动库存写进 Redis。
 * 真实项目里这一步在活动开始前由定时任务/运营后台做，
 * 练习项目暴露成命令方便手动触发。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.SECKILL_WARM_UP)，extends BaseCmd
 *      构造器注入 SeckillService。
 *   2. validate：requireLong(params, "spuId")
 *   3. doCmd：
 *        seckillService.warmUp(Long.valueOf(params.get("spuId")));
 *        return "预热完成";
 */
// TODO: 定义 SeckillWarmUpCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SECKILL_WARM_UP)
public class SeckillWarmUpCmd extends BaseCmd{
    private SeckillService seckillService;
    public SeckillWarmUpCmd(SeckillService seckillService) {
        this.seckillService = seckillService;
    }
    public void validate(Map<String,String>params){
        requireLong(params,"spuId");
    }
    public Object doCmd(Map<String,String>params){
        seckillService.warmUp(Long.valueOf(params.get("spuId")));
        return "预热完成";
    }
}
