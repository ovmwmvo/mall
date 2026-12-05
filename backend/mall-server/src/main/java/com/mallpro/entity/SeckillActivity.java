package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 【第6期 · 秒杀活动实体】完整版
 *
 * 一个商品同时只能有一个秒杀活动（uk_spu 唯一键）。
 * total_stock 是秒杀专属库存，和 goods_spu.stock（普通库存）分开——
 * 秒杀库存独立核算，避免秒杀和普通购买互相干扰。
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
