package com.mallpro.security;

import lombok.Data;

import java.util.List;

/**
 * 【第 2 步 · 登录态对象】
 * 任务：定义一个 JavaBean，装当前登录用户的信息。
 * JavaBean 规范提醒：字段 private + public getter/setter（@Data 帮你生成），
 * 别写成 public 字段——这是你之前在 mini-ruoyi 里练过的点。
 */
// TODO: 定义 LoginUser 类
@Data
public class LoginUser {
    private Long userId;
    private Long tenantId;
    private String username;
    private String nickname;
    private List<String> permissions;// 权限标识，如 goods:list
    private List<String> roles;// 角色标识，如 super_admin
    /**
     * 用户类型：空/不设置 = 后台用户（默认兼容），"member" = C 端业主。
     * C 端专属命令靠它拒绝后台 token，后台命令靠 permission 拒绝 member token。
     */
    private String userType;
    /** JWT 的 jti：登出时按它把这一张 token 写进 Redis 黑名单 */
    private String jti;
    /** 签发时间（epoch 毫秒）：用户级撤销按毫秒比较，同秒重新登录的新 token 不会被误伤 */
    private Long issuedAtMs;
    /** 过期时间（epoch 秒）：登出写黑名单时算 TTL（token 剩余有效期） */
    private Long expiresAt;
    /** 【默认口令强制修改】仍在使用默认口令：业务入口只允许改密/登出/whoami/续期 */
    private boolean mustChangePassword;
}
