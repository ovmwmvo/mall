package com.mallpro.common;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.SerializationContext;

/**
 * 【响应侧手机号脱敏 · 2026-12-23】
 *
 * 只作用于 JSON 序列化（HTTP 响应），不影响 MyBatis 读写与业务代码里读取明文：
 *   13812345678 → 138****5678
 * 非 11 位手机号（null / 空 / 历史测试数据）原样输出，避免破坏兼容性。
 *
 * Boot 4 默认 ObjectMapper 是 Jackson 3（tools.jackson.databind），
 * 而 jackson-databind 2.x 仅由 jjwt-jackson 传递，故必须用 tools.jackson.* 的注解与基类；
 * 放在两进程各一份（mall-api 保持零第三方依赖，与 ParamValidator 同例）。
 * 审计侧脱敏在 AuditMaskUtil（请求参数），二者是不同链路，各管各的。
 */
public class MobileMaskSerializer extends ValueSerializer<String> {

    public static String mask(String phone) {
        if (phone == null || !phone.matches("1\\d{10}")) return phone;
        return phone.substring(0, 3) + "****" + phone.substring(7);
    }

    @Override
    public void serialize(String value, JsonGenerator gen, SerializationContext context) {
        gen.writeString(mask(value));
    }
}
