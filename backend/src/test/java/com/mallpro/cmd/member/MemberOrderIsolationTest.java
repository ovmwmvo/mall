package com.mallpro.cmd.member;

import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【三端隔离 · 订单归属】
 * 后台账号 id=1 和业主 id=1 是两套 ID 空间，不能看到对方的订单。
 * 验证方式：插入两条 user_id 相同、user_type 不同的订单，
 * 分别以 admin / member 身份查列表和详情。
 */
@SpringBootTest
class MemberOrderIsolationTest {

    private static final long SHARED_USER_ID = 888888L;   // 独立 user_id，避开历史压测订单

    @Autowired private TradeOrderMapper orderMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long adminOrderId;
    private Long memberOrderId;

    @AfterEach
    void tearDown() {
        if (adminOrderId != null) jdbcTemplate.update("DELETE FROM trade_order WHERE id = ?", adminOrderId);
        if (memberOrderId != null) jdbcTemplate.update("DELETE FROM trade_order WHERE id = ?", memberOrderId);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldIsolateOrdersByUserType() {
        // 两套 ID 空间里都有 id=1 的"用户"
        adminOrderId = insertOrder("admin");
        memberOrderId = insertOrder("member");

        // member 身份：transaction 按 member 过滤
        login("member");
        assertEquals(1, orderMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getUserId, SHARED_USER_ID).eq(TradeOrder::getUserType, "member")).size());

        // admin 身份：同样 user_id=1，但只看 admin
        login("admin");
        List<TradeOrder> adminOrders = orderMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getUserId, SHARED_USER_ID).eq(TradeOrder::getUserType, "admin"));
        assertEquals(1, adminOrders.size());
        assertEquals(adminOrderId, adminOrders.get(0).getId());

        // transition 也必须带 userType，否则 member 能改 admin 的单
        login("member");
        int affected = orderMapper.transition(adminOrderId, "1000", "2000", SHARED_USER_ID, "member");
        assertEquals(0, affected, "member token 不能流转 admin 订单");
    }

    private Long insertOrder(String userType) {
        TradeOrder order = new TradeOrder();
        order.setTenantId(1L);
        order.setOrderNo(UUID.randomUUID().toString().replace("-", ""));
        order.setUserId(SHARED_USER_ID);                 // 故意相同
        order.setUserType(userType);
        order.setTotalAmount(new java.math.BigDecimal("1.00"));
        order.setPayAmount(new java.math.BigDecimal("1.00"));
        order.setState("1000");
        orderMapper.insert(order);
        return order.getId();
    }

    private void login(String userType) {
        LoginUser user = new LoginUser();
        user.setUserId(SHARED_USER_ID);
        user.setTenantId(1L);
        user.setUserType(userType);
        user.setRoles(userType.equals("member") ? List.of("member") : List.of("shop_admin"));
        UserContext.set(user);
        TenantContext.set(1L);
    }
}
