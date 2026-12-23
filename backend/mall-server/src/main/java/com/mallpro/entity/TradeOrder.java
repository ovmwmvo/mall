package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 【第5期 · 订单主表实体】完整版
 * state 是支付状态机（字符串）：
 *   1000 待支付 → 2000 已支付 → 3000 已发货 → 4000 已完成
 *   5000 已取消（从 1000 转）
 * 用字符串而非数字是为了以后加状态不破坏顺序。
 * orderNo 唯一索引 + seckillKey 唯一索引（后者是第6期秒杀幂等用）。
 */
@Data
@TableName("trade_order")
public class TradeOrder {
    private Long id;
    private Long tenantId;
    private String orderNo;
    private Long userId;
    private String userType;         // admin / member，与后台账号、业主两套 ID 空间配套
    private Long addressId;          // 收货地址引用（下单时校验归属）
    private String receiver;         // 收货人快照
    // 响应侧手机号脱敏（库内仍存明文）；Jackson 3 / 2 双注解兼容 Boot 4 + jjwt-jackson
    @tools.jackson.databind.annotation.JsonSerialize(using = com.mallpro.common.MobileMaskSerializer.class)
    @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = com.mallpro.common.MobileMaskSerializerJ2.class)
    private String phone;            // 电话快照
    private String addressDetail;    // 完整地址文本快照（省市区+详细）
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
