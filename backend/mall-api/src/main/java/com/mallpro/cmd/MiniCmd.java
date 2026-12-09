package com.mallpro.cmd;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 【第 2 步 · 命令注解】
 *
 * 任务：定义一个贴在 Cmd 类上的注解，声明三件事：serviceCode（命令名）、permission（需要的权限）、
 *      allowAnonymous（是否允许匿名调用）。
 * 提示：
 *    元注解（照抄，理解含义即可）：
 *        @Target(ElementType.TYPE)          -- 只能贴在类上
 *        @Retention(RetentionPolicy.RUNTIME) -- 运行时保留，Spring 才能反射读到
 *    用法（在 LoginCmd 上会看到）：
 *        @MiniCmd(serviceCode = "auth.login")
 * * 为什么需要它：CmdRegistry 靠它建索引（serviceCode → Cmd 对象），
 * AppController 靠它的 permission 做权限校验，靠 allowAnonymous 决定要不要先登录。
 * 注解就是命令的"元数据标签"。
 *
 * 【安全语义 · 2026-12-09 代码审计订正】
 * 原来这里的注释写的是「permission 默认空串 = 登录即可」，但 AppController 的实现是
 * 「permission 为空 → 不检查登录」，两者不一致，导致匿名可调用 seckill:compensate 等命令。
 * 现在把"要不要登录"独立成一个显式属性：默认 false = 必须先登录（默认拒绝），
 * 只有登录/注册这类本来就没有身份的命令才显式写 allowAnonymous = true。
 */

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface MiniCmd {
    // 没有默认值，必须写
    String serviceCode();

    // 权限码：默认空串 = 登录即可，不校验具体权限。
    // 注意它管的是"登录后还能不能做"，不管"要不要登录"——后者由 allowAnonymous 管。
    String permission() default "";

    // 是否允许匿名调用。默认 false = 必须先登录（默认拒绝，安全侧兜底）。
    // 只有 auth.login / member.login / member.register 这类"调用时还没有身份"的命令
    // 才显式设为 true；设了 true 就绕开 AppController 的登录闸门。
    boolean allowAnonymous() default false;

}
