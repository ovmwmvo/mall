package com.mallpro.validation.req;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * C 端业主注册参数 DTO。
 * 演示 @Pattern（正则）、@Size（长度）、@NotBlank（非空非空白）的迁移——
 * 这些以前都是 MemberRegisterCmd 里手写的 if + Pattern.matches。
 *
 * 把常量收进注解后，校验规则从"藏在命令实现里"变成"声明在 DTO 上"，
 * 前端/文档/测试可以照着同一个 DTO 对齐口径。
 */
public class MemberRegisterReq {

    @NotBlank(message = "缺少参数：username")
    @Pattern(regexp = "^[a-zA-Z0-9_]{3,30}$", message = "账号需 3~30 位字母/数字/下划线")
    private String username;

    @NotBlank(message = "缺少参数：password")
    @Size(min = 6, max = 50, message = "密码长度需 6~50")
    private String password;

    @NotNull(message = "缺少参数：tenantId")
    @Min(value = 0, message = "tenantId 不能为负数")
    private Long tenantId;

    private String nickname;

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getNickname() { return nickname; }
    public void setNickname(String nickname) { this.nickname = nickname; }
}
