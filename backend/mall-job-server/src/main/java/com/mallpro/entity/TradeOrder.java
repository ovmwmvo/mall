package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 【第 12 期 · 订单主表实体（本进程只用到其中一部分字段）】
 *
 * 为什么整份复制而不是只留 8 个字段：
 * 实体是表的镜像，字段少一半会让"这个进程到底能写什么"变得含糊。
 * 更实际的理由是 Mapper 里的 @Insert / @Select 都是手写列名的，
 * 实体与表结构对不上时，改表的人很难发现另一边还有一份残缺副本。
 *
 * 本进程真正会写的只有：tenant_id / order_no / user_id / user_type /
 * total_amount / pay_amount / state / seckill_key（见 TradeOrderMapper）。
 */
@Data
@TableName("trade_order")
public class TradeOrder {
    private Long id;
    private Long tenantId;
    private String orderNo;
    private Long userId;
    private String userType;         // admin / member
    private Long addressId;
    private String receiver;
    private String phone;
    private String addressDetail;
    private BigDecimal totalAmount;
    private BigDecimal payAmount;
    private String state;
    private Date payTime;
    private Date deliveredTime;
    private String seckillKey;
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
