package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 【第 12 期 · 秒杀活动实体】
 *
 * 对账需要 total_stock 和 seckill_price：前者算库存差额，后者补建订单时定金额。
 * 注意 seckill_price 必须由本进程从库里读，不能信消息里的 totalAmount——
 * 补建订单的金额要和活动配置一致，否则"补偿"本身就成了资损入口。
 */
@Data
@TableName("seckill_activity")
public class SeckillActivity {
    private Long id;
    private Long tenantId;
    private Long spuId;
    private BigDecimal seckillPrice;
    private Integer totalStock;
    private Date startTime;
    private Date endTime;
    private Integer status;
    private Date createdAt;
}
