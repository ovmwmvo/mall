package com.mallpro.service;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 【第6期 D4 · 对账结果】
 *
 * 一次对账产出的差异清单。D5 补偿任务会拿这份清单去修复：
 *   - missingUserIds：Redis 说抢到了、数据库却没订单 → 少卖，要补建订单
 *   - extraUserIds  ：数据库有订单、Redis 幂等集合却没有 → 多卖，要排查/回补库存
 *   - stockGap      ：stock + 已抢人数 与 totalStock 的差额，非 0 说明库存账目不平
 *   - overSold      ：订单数超过活动总库存，严重超卖
 */
@Data
public class ReconcileResult {

    private Long spuId;
    private Integer totalStock;
    private Integer stock;
    private Integer userCount;
    private Integer orderCount;
    private List<Long> missingUserIds = new ArrayList<>();
    private List<Long> extraUserIds = new ArrayList<>();
    private Integer stockGap;
    private boolean overSold;

    public boolean hasIssue() {
        return !missingUserIds.isEmpty() || !extraUserIds.isEmpty()
                || (stockGap != null && stockGap != 0) || overSold;
    }

    @Override
    public String toString() {
        return "spuId=" + spuId
                + ", 总库存=" + totalStock + ", Redis库存=" + stock
                + ", 已抢人数=" + userCount + ", 订单数=" + orderCount
                + ", 库存差额=" + stockGap
                + ", 少卖用户=" + missingUserIds
                + ", 多卖用户=" + extraUserIds
                + ", 超卖=" + overSold;
    }
}
