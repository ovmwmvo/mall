package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 【C 端业主】与后台 sys_user 彻底分开。
 * 一个业主属于某个 tenant（一个租户 = 一个小区 / 一家商家）。
 */
@Data
@TableName("member_user")
public class MemberUser {
    private Long id;
    private Long tenantId;
    private String username;
    private String password;
    private String nickname;
    private String phone;
    private Integer status;
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
