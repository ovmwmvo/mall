package com.mallpro.cmd.seckill;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.service.ReconcileResult;
import com.mallpro.service.SeckillReconcileService;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 【第6期 D4 · 手动触发对账】
 *
 * 定时任务在后台跑，但排查问题时需要能随时手动看一次结果，
 * 所以暴露成一个命令（和 seckill:warmUp 一样的思路）：
 *   GET /app/seckill:reconcile            → 全部活动
 *   GET /app/seckill:reconcile?spuId=1    → 只看某个商品
 *
 * 返回结果里的 missingUserIds / extraUserIds 就是 D5 补偿要处理的清单。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.SECKILL_RECONCILE)
public class SeckillReconcileCmd extends BaseCmd {

    private final SeckillReconcileService service;

    public SeckillReconcileCmd(SeckillReconcileService service) {
        this.service = service;
    }

    @Override
    public void validate(Map<String, String> params) {
        if (params.get("spuId") != null && !params.get("spuId").isBlank()) {
            requireLong(params, "spuId");
        }
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        String raw = params.get("spuId");
        if (raw != null && !raw.isBlank()) {
            ReconcileResult result = service.reconcileOne(Long.valueOf(raw));
            return result == null ? Collections.emptyList() : List.of(result);
        }
        return service.reconcileAll();
    }
}
