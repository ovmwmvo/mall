package com.mallpro.cmd.seckill;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.service.SeckillCompensateService;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【第6期 D4 · 手动触发补偿】
 *
 * GET /app/seckill:compensate → 立即跑一轮：补建少卖订单 + 认领 Pending 消息，
 * 返回本轮修复数量。平时由定时任务自动跑，这个命令用于故障演练和排查。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SECKILL_COMPENSATE)
public class SeckillCompensateCmd extends BaseCmd {

    private final SeckillCompensateService service;

    public SeckillCompensateCmd(SeckillCompensateService service) {
        this.service = service;
    }

    @Override
    public void validate(Map<String, String> params) {
        // 无参数
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        return Map.of("fixed", service.compensate());
    }
}
