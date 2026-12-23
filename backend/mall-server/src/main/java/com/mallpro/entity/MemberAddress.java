package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 【C 端 · 收货地址实体】
 * 字段照 member_address 表。归属是 (tenant_id, user_id)，
 * 其中 user_id 指的是 member_user.id（C 端业主），不是后台 sys_user.id。
 * is_default：1 = 默认地址。同一业主最多一条默认地址，
 * 修改默认由命令层"先清后设"保证，表上不建唯一约束（允许短暂 0 条默认）。
 */
@Data
@TableName("member_address")
public class MemberAddress {
    private Long id;
    private Long tenantId;
    private Long userId;
    private String receiver;      // 收货人姓名
    // 响应侧手机号脱敏（库内仍存明文）；Jackson 3 / 2 双注解兼容 Boot 4 + jjwt-jackson
    @tools.jackson.databind.annotation.JsonSerialize(using = com.mallpro.common.MobileMaskSerializer.class)
    @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = com.mallpro.common.MobileMaskSerializerJ2.class)
    private String phone;         // 联系电话
    private String province;      // 省
    private String city;          // 市
    private String district;      // 区/县
    private String detail;        // 详细地址（街道门牌）
    private Integer isDefault;    // 1默认 0普通
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
