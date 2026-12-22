package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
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
    /** BCrypt 哈希绝不随实体序列化返回（同 SysUser）；@JsonIgnore 只影响 JSON 输出，不影响 MyBatis 读写 */
    @JsonIgnore
    private String password;
    /** 1=仍是默认口令（登录/改密时维护，启动自检用）。不对外序列化。 */
    @JsonIgnore
    private Integer weakPassword;
    private String nickname;
    private String phone;
    private Integer status;
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
