package com.mallpro.common;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 【第 10 期 · 双进程共享脱敏规则】
 *
 * 拆成主服务 + system-server 后，两个进程都会发 RequestEvent 写审计。
 * 脱敏规则必须只有一份实现——否则 system-server 侧漏掉 password 打码，
 * 就会在审计表里写出明文口令（真实事故里踩过）。
 * 放在 api 模块：纯 JDK 实现，两个进程都依赖它，规则天然一致。
 */
public final class AuditMaskUtil {

    /** 按 key 名打码：新增敏感字段只改这一处，两边同时生效。 */
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password", "newPassword", "oldPassword", "token",
            // 2026-12-22：refresh 改 httpOnly Cookie 后，入口会把 Cookie 里的值补进 params，
            // 不打码就会把 7 天有效的刷新令牌明文写进审计表
            "refreshToken", "captchaCode",
            "secret", "accessKey", "idCard");

    private AuditMaskUtil() {}

    public static Map<String, String> mask(Map<String, String> params) {
        if (params == null || params.isEmpty()) return Collections.emptyMap();
        Map<String, String> copy = new LinkedHashMap<>(params);
        for (String key : SENSITIVE_KEYS) {
            if (copy.containsKey(key)) copy.put(key, "******");
        }
        return copy;
    }
}
