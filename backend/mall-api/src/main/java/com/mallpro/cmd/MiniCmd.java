package com.mallpro.cmd;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 【第 2 步 · 命令注解】
 *
 * 任务：定义一个贴在 Cmd 类上的注解，声明两件事：serviceCode（命令名）和 permission（需要的权限）。
 *
 * 提示：
 *   1. 元注解（照抄，理解含义即可）：
 *        @Target(ElementType.TYPE)          -- 只能贴在类上
 *        @Retention(RetentionPolicy.RUNTIME) -- 运行时保留，Spring 才能反射读到
 *   2. 注解体里声明两个成员：
 *        String serviceCode();                  -- 没有默认值，必须写
 *        String permission() default "";        -- 默认空串 = 登录即可，不校验具体权限
 *   3. 用法（在 LoginCmd 上会看到）：
 *        @MiniCmd(serviceCode = "auth.login")
 *
 * 为什么需要它：CmdRegistry 靠它建索引（serviceCode → Cmd 对象），
 * AppController 靠它的 permission 做权限校验。注解就是命令的"元数据标签"。
 */
// TODO: 定义 MiniCmd 注解
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface MiniCmd {
    String serviceCode();
    String permission() default "";

}
