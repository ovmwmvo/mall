package com.mallpro.cmd.member;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mallpro.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【响应侧手机号脱敏 · 业主端】
 * 验证 address:add / address:list 响应回显 138****5678，
 * 而库内 member_address.phone 仍是明文 13812345678（只改序列化，不改存储与业务读取）。
 */
@SpringBootTest
@AutoConfigureMockMvc
class MemberPhoneMaskTest {

    @Autowired private MockMvc mvc;
    @Autowired private MemberRegisterCmd registerCmd;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    private String username;

    @BeforeEach
    void setUp() {
        username = "masktest-" + System.nanoTime();
        registerCmd.doCmd(Map.of("username", username, "password", "secret123",
                "tenantId", "1", "nickname", "脱敏测试"));
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM member_address WHERE user_id IN (SELECT id FROM member_user WHERE username = ?)", username);
        jdbcTemplate.update("DELETE FROM member_user WHERE username = ?", username);
        UserContext.clear();
        com.mallpro.tenant.TenantContext.clear();
    }

    @Test
    void addressPhoneMaskedInResponseButPlainInDb() throws Exception {
        MvcResult login = mvc.perform(post("/app/member.login")
                        .param("username", username).param("password", "secret123").param("tenantId", "1"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String token = objectMapper.readTree(login.getResponse().getContentAsString())
                .get("data").get("token").asText();

        String add = mvc.perform(post("/app/address:add")
                        .header("Authorization", "Bearer " + token)
                        .param("receiver", "张三").param("phone", "13812345678")
                        .param("province", "广东省").param("city", "深圳市")
                        .param("district", "南山区").param("detail", "科技园 1 号"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        assertFalse(add.contains("13812345678"), "新增响应不能回显明文手机号：" + add);
        assertTrue(add.contains("138****5678"), "新增响应应回显脱敏手机号：" + add);

        String list = mvc.perform(get("/app/address:list")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        assertFalse(list.contains("13812345678"), "地址列表不能回显明文手机号：" + list);
        assertTrue(list.contains("138****5678"), "地址列表应回显脱敏手机号：" + list);

        String dbPhone = jdbcTemplate.queryForObject(
                "SELECT phone FROM member_address WHERE user_id = (SELECT id FROM member_user WHERE username = ?)",
                String.class, username);
        assertEquals("13812345678", dbPhone, "库内仍应保存明文，供下单快照等业务读取");
    }
}
