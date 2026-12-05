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
 * 【前置件验收】三架马车第一驾：上下文透传 + 防伪造
 *
 * 覆盖三种请求：
 *   1. 伪造 X-Mall-* 头（无令牌）→ 403，且响应体带明确文案
 *   2. 合法内部令牌 + 上下文头 → system.context.echo 回显还原后的租户/用户/权限
 *   3. 普通请求（无内部头）→ 不受影响（登录接口照常工作）
 */
@SpringBootTest
@AutoConfigureMockMvc
class ContextPropagationFilterTest {

    @Autowired private MockMvc mvc;

    @Value("${mall.internal.token}") private String internalToken;

    @Test
    void shouldRejectForgedInternalHeaders() throws Exception {
        mvc.perform(get("/app/system.context.echo")
                        .header(ContextPropagation.HEADER_TENANT_ID, "2")
                        .header(ContextPropagation.HEADER_USER_ID, "999"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.msg").value("禁止伪造内部上下文头"));
    }

    @Test
    void shouldRejectForgedToken() throws Exception {
        mvc.perform(get("/app/system.context.echo")
                        .header(ContextPropagation.HEADER_INTERNAL_TOKEN, "wrong-token")
                        .header(ContextPropagation.HEADER_TENANT_ID, "2"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void shouldRestoreContextFromValidInternalHeaders() throws Exception {
        mvc.perform(get("/app/system.context.echo")
                        .header(ContextPropagation.HEADER_INTERNAL_TOKEN, internalToken)
                        .header(ContextPropagation.HEADER_TENANT_ID, "2")
                        .header(ContextPropagation.HEADER_USER_ID, "42")
                        .header(ContextPropagation.HEADER_USERNAME, "internal-caller")
                        .header(ContextPropagation.HEADER_PERMISSIONS, "goods:list,order:list")
                        .header(ContextPropagation.HEADER_ROLES, "shop_admin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.tenantId").value(2))
                .andExpect(jsonPath("$.data.userId").value(42))
                .andExpect(jsonPath("$.data.username").value("internal-caller"))
                .andExpect(jsonPath("$.data.permissions[0]").value("goods:list"))
                .andExpect(jsonPath("$.data.roles[0]").value("shop_admin"))
                .andExpect(jsonPath("$.data.platform").value(false));
    }

    @Test
    void shouldRestorePlatformContext() throws Exception {
        mvc.perform(get("/app/system.context.echo")
                        .header(ContextPropagation.HEADER_INTERNAL_TOKEN, internalToken)
                        .header(ContextPropagation.HEADER_TENANT_ID, "0")
                        .header(ContextPropagation.HEADER_USER_ID, "1")
                        .header(ContextPropagation.HEADER_USERNAME, "platform"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.platform").value(true));
    }

    @Test
    void shouldNotAffectPlainRequest() throws Exception {
        // 无任何内部头：过滤器放行，后续 JwtAuthFilter 因无 Authorization 不设上下文，
        // ContextEchoCmd 的 requireLogin() 会返回 401——证明内部头逻辑没有误放行。
        mvc.perform(get("/app/system.context.echo"))
                .andExpect(jsonPath("$.code").value(401));
    }
}
