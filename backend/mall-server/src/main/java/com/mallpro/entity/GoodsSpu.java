package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 【第5期 · 商品 SPU 实体】完整版（不是练习骨架）
 *
 * SPU = Standard Product Unit，商品聚合（如"iPhone 15"），区别于 SKU（具体规格）。
 * 字段照 goods_spu 表：注意 price 用 BigDecimal（金额绝不能用 double，有精度误差）。
 */
@Data
@TableName("goods_spu")
public class GoodsSpu {
    private Long id;
    private Long tenantId;
    private Long categoryId;
    private String name;
    private String subtitle;
    private String mainImage;
    private BigDecimal price;
    private Integer stock;
    private Integer status;
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
