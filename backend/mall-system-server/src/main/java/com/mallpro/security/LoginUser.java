package com.mallpro.security;

import lombok.Data;

import java.util.List;

/**
 * 【第 2 步 · 登录态对象】
 * 任务：定义一个 JavaBean，装当前登录用户的信息。
 */
//这个对象放在 UserContext 的 ThreadLocal 里，Cmd 层随时能取"是谁在操作"。
@Data
public class LoginUser {
    private Long userId;
    private Long tenantId;
    private String username;
    private String nickname;
    private List<String> permissions;//权限标识，如 goods:list
    private List<String> roles;     //角色标识，如 super_admin
    /**
     * 用户类型：空/不设置 = 后台用户（默认兼容），"member" = C 端业主。
     * C 端专属命令靠它拒绝后台 token，后台命令靠 permission 拒绝 member token。
     */
    private String userType;
}
