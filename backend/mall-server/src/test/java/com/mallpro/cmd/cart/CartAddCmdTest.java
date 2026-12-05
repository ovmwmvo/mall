package com.mallpro.cmd.cart;

import com.mallpro.mapper.TradeCartMapper;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【回归测试】购物车逻辑删除后再次加购。
 *
 * 唯一键 (tenant_id,user_id,spu_id) 不区分 deleted，
 * 下单后旧行 deleted=1 仍占着唯一键——过去直接 insert 会报约束冲突。
 */
@SpringBootTest
class CartAddCmdTest {

    private static final long USER_ID = 888777L;

    @Autowired
    private CartAddCmd cmd;

    @Autowired
    private TradeCartMapper cartMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM trade_cart WHERE user_id = ?", USER_ID);
        jdbcTemplate.update("INSERT INTO trade_cart (tenant_id, user_id, spu_id, quantity, deleted) " +
                "VALUES (0, ?, 3, 1, 1)", USER_ID);
        LoginUser user = new LoginUser();
        user.setUserId(USER_ID);
        user.setTenantId(0L);
        UserContext.set(user);
        TenantContext.set(0L);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
        TenantContext.clear();
        jdbcTemplate.update("DELETE FROM trade_cart WHERE user_id = ?", USER_ID);
    }

    @Test
    void shouldReviveSoftDeletedCartRow() {
        cmd.doCmd(Map.of("spuId", "3", "quantity", "2"));

        Integer quantity = jdbcTemplate.queryForObject(
                "SELECT quantity FROM trade_cart WHERE user_id = ? AND spu_id = 3", Integer.class, USER_ID);
        Integer deleted = jdbcTemplate.queryForObject(
                "SELECT deleted FROM trade_cart WHERE user_id = ? AND spu_id = 3", Integer.class, USER_ID);
        assertEquals(2, quantity);
        assertEquals(0, deleted, "旧行应被复活，而不是插入新行");
    }
}
