package com.mallpro.tenant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 【主服务侧 · 前置件验收】第 10 期后的职责变化：
 *
 * 拆分前：本测试验证"过滤器还原上下文 + echo 命令回显"。
 * 拆分后：echo 命令归 system-server，主服务只验证两件事——
 *   1. 伪造内部头一律 403（过滤器本身，与命令归属无关）
 *   2. 合法内部头的 system:* 请求能穿过过滤器到达网关层（转发因 8090 未启动返回 502）
 *
 * 完整的"还原上下文 + echo 回显"验收见 mall-system-server 模块的同名测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
class ContextPropagationFilterTest {

    @Autowired private MockMvc mvc;

    @Value("${mall.internal.token}") private String internalToken;

    @Test
    void shouldRejectForgedInternalHeaders() throws Exception {
        mvc.perform(get("/app/system:user:list")
                        .header(ContextPropagation.HEADER_TENANT_ID, "2")
                        .header(ContextPropagation.HEADER_USER_ID, "999"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("禁止伪造内部上下文头"));
    }

    @Test
    void shouldRejectForgedToken() throws Exception {
        mvc.perform(get("/app/tenant:list")
                        .header(ContextPropagation.HEADER_INTERNAL_TOKEN, "wrong-token")
                        .header(ContextPropagation.HEADER_TENANT_ID, "2"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void shouldPassValidInternalHeadersToGateway() throws Exception {
        // 合法内部头 → 过滤器放行 → 网关识别 system:* 前缀尝试转发。
        // 单测环境未启动 8090，所以期望 502（转发失败），而不是 403（被过滤器拦）或 404（没路由）。
        // 502 证明请求已穿过过滤器并触发了网关转发逻辑。
        mvc.perform(get("/app/system.context.echo")
                        .header(ContextPropagation.HEADER_INTERNAL_TOKEN, internalToken)
                        .header(ContextPropagation.HEADER_TENANT_ID, "2")
                        .header(ContextPropagation.HEADER_USER_ID, "42")
                        .header(ContextPropagation.HEADER_USERNAME, "internal-caller"))
                .andExpect(jsonPath("$.code").value(502));
    }
}
