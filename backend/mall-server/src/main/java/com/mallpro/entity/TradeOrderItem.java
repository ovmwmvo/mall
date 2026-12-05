package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 【第5期 · 订单明细实体】完整版
 *
 * 一行 = 订单里的一种商品。为什么存 spuName/price 快照：
 * 商品以后改名改价，历史订单不能跟着变——所以要复制一份当时的值存下来。
 * 这是电商系统的经典设计：订单快照。
 */
@Data
@TableName("trade_order_item")
public class TradeOrderItem {
    private Long id;
    private Long tenantId;
    private Long orderId;
    private Long spuId;
    private String spuName;
    private BigDecimal price;
    private Integer quantity;
    private Date createdAt;
    private Integer deleted;
}
