package com.mallpro.common;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;

import java.io.IOException;

/**
 * 【响应侧手机号脱敏 · Jackson 2 版】
 *
 * 项目同时存在 Jackson 3（tools.jackson，Boot 4 starter-web 默认）与
 * Jackson 2（com.fasterxml.jackson，jjwt-jackson 0.12.5 传递，JWT 解析硬依赖，不能排除）。
 * 容器里的 ObjectMapper / HttpMessageConverter 具体用哪套取决于 bean 装配，
 * 因此实体 phone 字段同时标注 Jackson 3 与 Jackson 2 的 @JsonSerialize，确保两种都能脱敏。
 */
public class MobileMaskSerializerJ2 extends JsonSerializer<String> {

    @Override
    public void serialize(String value, JsonGenerator gen, SerializerProvider provider) throws IOException {
        gen.writeString(MobileMaskSerializer.mask(value));
    }
}
