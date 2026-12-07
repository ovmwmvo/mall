package com.mallpro.tenant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 【主服务侧 · 前置件验收】第 11 期后的职责：
 *
 * 拆分前：本测试验证"过滤器还原上下文 + echo 命令回显"。
 * 第 10 期：echo 归 system-server，主服务只验伪造头 403 + 合法头能穿过过滤器。
 * 第 11 期：SystemGateway 下线，主服务连 system:* 都不认识（404 由 CmdRegistry 给出）。
 *           本测试只剩一个目的——**防伪造内部头**：任何 X-Mall-* 头没有合法令牌一律 403。
 *
 * 完整的"还原上下文 + echo 回显"验收见 mall-system-server 模块的同名测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
class ContextPropagationFilterTest {

    @Autowired private MockMvc mvc;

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
}
