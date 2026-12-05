package com.mallpro.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 【第 2 步 · 用户实体】
 *
 * 任务：定义与数据库 sys_user 表对应的实体类（JavaBean）。
 *
 * 提示：
 *   1. 加 @Data（getter/setter）+ @TableName("sys_user")（告诉 MyBatis-Plus 对应哪张表）。
 *   2. 字段和表列名一一对应（驼峰映射已开启，user_name → userName 自动转）：
 *        Long id, Long tenantId, String username, String password,
 *        String nickname, String phone, String email,
 *        Integer status, Date createdAt, Date updatedAt, Integer deleted
 *   3. 不用写 getter/setter/构造器——@Data 全包了。这就是 Lombok 的价值。
 *
 * 对照 schema.sql 里 sys_user 表的列看一遍，字段类型要对得上（BIGINT→Long,
 * VARCHAR→String, TINYINT→Integer, DATETIME→Date）。
 */
// TODO: 定义 SysUser 实体
@Data
@TableName("sys_user")
public class SysUser {
    private Long id;
    private Long tenantId;
    private String username;
    private String password;
    private String nickname;
    private String phone;
    private String email;
    private Integer status;
    private Date createdAt;
    private Date updatedAt;
    private Integer deleted;
}
