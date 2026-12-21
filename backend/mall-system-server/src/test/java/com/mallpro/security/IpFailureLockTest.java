package com.mallpro.security;

import com.mallpro.service.LoginGuardService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 【IP 维度失败封禁验收】system-server 侧（单独一个上下文，阈值与本类意图对齐）
 *
 * 场景：同一 IP 换着不同用户名猜密码（每个账号只错 1 次，账号维度锁不住）→
 *   窗口内 IP 累计失败 3 次 → 封禁该 IP；
 *   之后该 IP 即使拿正确账号密码也 429「当前网络登录失败次数过多」；
 *   换一个 IP 正常登录。
 * 配置：ip-limit-per-minute=50（速率上限调大，避免先被速率拦截）、ip-max-failures=3、
 *       max-failures=50（账号维度调大，证明拦截来自 IP 维度而不是账号锁定）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "mall.login.ip-limit-per-minute=50",
        "mall.login.ip-max-failures=3",
        "mall.login.max-failures=50",
        "mall.login.lock-minutes=1",
        "mall.login.fail-window-minutes=2"
})
class IpFailureLockTest {

    @Autowired private MockMvc mvc;
    @Autowired private LoginGuardService guard;
    @Autowired private StringRedisTemplate redis;

    private JdbcTemplate jdbcTemplate;

    @Autowired
    void setSystemDataSource(@Qualifier("systemDs") DataSource systemDs) {
        this.jdbcTemplate = new JdbcTemplate(systemDs);
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("UPDATE sys_user SET status=1 WHERE username='shopadmin' AND tenant_id=1 AND deleted=0");
        guard.clear("admin", "shopadmin");
    }

    @AfterEach
    void tearDown() {
        guard.clear("ip", "198.51.100.31");
        guard.clear("ip", "198.51.100.32");
        redis.delete("login:ipRate:198.51.100.31");
        redis.delete("login:ipRate:198.51.100.32");
        guard.clear("admin", "shopadmin");
    }

    @Test
    void ipFailureLockBlocksDistributedAccountGuessing() throws Exception {
        String ip = "198.51.100.31";
        // 同一 IP 换 3 个不同用户名各猜 1 次（账号维度都只错 1 次，锁不住）→ 第 3 次触发 IP 封禁
        for (int i = 0; i < 2; i++) {
            mvc.perform(loginReq(ip, "nobody-" + i, "wrong"))
                    .andExpect(jsonPath("$.code").value(500))
                    .andExpect(jsonPath("$.msg").value("用户名或密码错误"));
        }
        mvc.perform(loginReq(ip, "nobody-2", "wrong"))
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.msg").value("当前网络登录失败次数过多，请稍后再试"));

        // 该 IP 已被封：即使用正确账号密码也拒（1 分钟锁 → 提示剩余分钟数）
        mvc.perform(loginReq(ip, "shopadmin", "123456"))
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.msg").value("当前网络登录失败次数过多，请 1 分钟后再试"));

        // 换 IP 正常登录
        mvc.perform(loginReq("198.51.100.32", "shopadmin", "123456"))
                .andExpect(jsonPath("$.code").value(200));
    }

    private MockHttpServletRequestBuilder loginReq(String xff, String username, String password) {
        return post("/app/auth.login")
                .header("X-Forwarded-For", xff)
                .param("username", username)
                .param("password", password);
    }
}
