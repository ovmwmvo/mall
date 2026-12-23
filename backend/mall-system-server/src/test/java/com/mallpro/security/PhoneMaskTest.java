package com.mallpro.security;

import com.mallpro.common.MobileMaskSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【响应侧手机号脱敏 · system 域】
 * 验证 Boot 4 / Jackson 3 的 ValueSerializer 注解确实生效：
 * system:user:list 与 auth.whoami 响应中不能出现明文手机号，必须是 138****0000。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PhoneMaskTest {

    @Autowired private MockMvc mvc;

    @Test
    void maskUtilHandlesValidAndInvalidPhones() {
        assertEquals("138****5678", MobileMaskSerializer.mask("13812345678"));
        assertEquals("138****0000", MobileMaskSerializer.mask("13800000000"));
        assertEquals(null, MobileMaskSerializer.mask(null));
        assertEquals("123", MobileMaskSerializer.mask("123"));
        assertEquals("not-a-phone", MobileMaskSerializer.mask("not-a-phone"));
    }

    @Test
    void userListAndWhoamiNeverExposePlainPhone() throws Exception {
        MvcResult login = mvc.perform(post("/app/auth.login")
                        .param("username", "admin").param("password", "123456"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String token = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(login.getResponse().getContentAsString()).get("data").get("token").asText();

        String list = mvc.perform(get("/app/system:user:list").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        assertFalse(list.contains("13800000000"), "用户列表不能回显明文手机号：" + list);
        assertTrue(list.contains("138****0000"), "用户列表应回显脱敏手机号：" + list);

        String whoami = mvc.perform(get("/app/auth.whoami").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        assertFalse(whoami.contains("13800000000"), "whoami 不能回显明文手机号：" + whoami);
        // whoami 本身不返回 phone 字段，这里只兜底确认无明文泄露
        com.mallpro.security.UserContext.clear();
        com.mallpro.tenant.TenantContext.clear();
    }
}
