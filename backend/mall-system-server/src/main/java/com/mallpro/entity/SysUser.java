package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.util.Date;

/**
 * 【第 2 步 · 用户实体】
 * * 任务：定义与数据库 sys_user 表对应的实体类（JavaBean）。
 * * 对照 schema.sql 里 sys_user 表的列看一遍，字段类型要对得上
 */
// 加 @Data（getter/setter）+ @TableName("sys_user")（告诉 MyBatis-Plus 对应哪张表）。
@Data
@TableName("sys_user")
public class SysUser {
    //字段和表列名一一对应（驼峰映射已开启，user_name → userName 自动转）：
    //（BIGINT→Long,VARCHAR→String, TINYINT→Integer, DATETIME→Date）。
    private Long id;
    private Long tenantId;
    private String username;
    /** 第 11 期：BCrypt 哈希绝不能随实体序列化返回（原 system:user:list 泄露）。
     *  @JsonIgnore 只影响 JSON 输出，不影响 MyBatis 读写数据库，也不影响登录验密。 */
    @JsonIgnore
    private String password;
    /** 1=仍是默认口令（登录/改密时维护，启动自检用）。不对外序列化。 */
    @JsonIgnore
    private Integer weakPassword;
    private String nickname;
    // 响应侧手机号脱敏（库内仍存明文）；Jackson 3 / 2 双注解兼容 Boot 4 + jjwt-jackson
    @tools.jackson.databind.annotation.JsonSerialize(using = com.mallpro.common.MobileMaskSerializer.class)
    @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = com.mallpro.common.MobileMaskSerializerJ2.class)
    private String phone;
    private String email;
    private Integer status;
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
