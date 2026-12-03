package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 【第5期 · 购物车实体】完整版
 *
 * 字段照 trade_cart 表。唯一键是 (tenant_id, user_id, spu_id)——
 * 同一用户同一商品只能有一条购物车记录，再加购是累加数量。
 */
@Data
@TableName("trade_cart")
public class TradeCart {
    private Long id;
    private Long tenantId;
    private Long userId;
    private Long spuId;
    private Integer quantity;
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
