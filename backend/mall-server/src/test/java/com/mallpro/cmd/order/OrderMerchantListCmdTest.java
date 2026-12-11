package com.mallpro.cmd.order;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.common.BizException;
import com.mallpro.common.PageResult;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.security.LoginUser;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【商家订单列表】核心不变量：
 *  1. 后台账号（tenant 1）能看到本租户全部订单，含 userType=member 的业主单；
 *  2. 跨租户订单不可见（tenant 0 的单不出现在 tenant 1 的列表）；
 *  3. 按 user_id 查的 order:list 看不到业主单（正是本命令要补的缺口）；
 *  4. 业主 token 调本命令被反向闸门挡住（403），防御纵深；
 *  5. tenantId 从 token 上下文取，前端传 tenantId 参数无效。
 */
@SpringBootTest
class OrderMerchantListCmdTest {

    private static final long TENANT_SHOP = 998001L;
    private static final long TENANT_OTHER = 998002L;
    private static final long MEMBER_USER = 998101L;
    private static final long SHOP_USER = 998102L;
    private static final String TAG = UUID.randomUUID().toString().substring(0, 8);

    @Autowired private OrderMerchantListCmd merchantListCmd;
    @Autowired private OrderListCmd listCmd;
    @Autowired private TradeOrderMapper orderMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long shopOrderId;
    private Long memberOrderId;
    private Long otherOrderId;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM trade_order WHERE order_no LIKE ?", "MERCH-" + TAG + "%");
        shopOrderId = insertOrder(TAG + "-S", TENANT_SHOP, SHOP_USER, "admin");
        memberOrderId = insertOrder(TAG + "-M", TENANT_SHOP, MEMBER_USER, "member");
        otherOrderId = insertOrder(TAG + "-O", TENANT_OTHER, SHOP_USER, "admin");
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM trade_order WHERE order_no LIKE ?", "MERCH-" + TAG + "%");
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldListMemberOrdersWithinSameTenant() {
        loginBackend(SHOP_USER, TENANT_SHOP);
        Map<String, String> params = new HashMap<>();
        params.put("pageSize", "100");
        merchantListCmd.validate(params);
        PageResult<?> page = (PageResult<?>) merchantListCmd.doCmd(params);

        List<?> records = page.getRecords();
        assertTrue(containsId(records, shopOrderId), "应包含本商户后台自己下的单");
        assertTrue(containsId(records, memberOrderId), "应包含本商户业主下的单（缺口修复点）");
        assertFalse(containsId(records, otherOrderId), "不得包含其他租户的单");
    }

    @Test
    void oldOrderListShouldNotSeeMemberOrder() {
        // 对照：老命令按 user_id+user_type，商家看不到业主单——证明新命令确有必要。
        loginBackend(SHOP_USER, TENANT_SHOP);
        Map<String, String> params = new HashMap<>();
        params.put("pageSize", "100");
        PageResult<?> page = (PageResult<?>) listCmd.doCmd(params);
        assertFalse(containsId(page.getRecords(), memberOrderId));
    }

    @Test
    void shouldRejectMemberToken() {
        LoginUser member = new LoginUser();
        member.setUserId(MEMBER_USER);
        member.setTenantId(TENANT_SHOP);
        member.setUserType("member");
        member.setRoles(List.of("member"));
        UserContext.set(member);
        TenantContext.set(TENANT_SHOP);

        BizException e = assertThrows(BizException.class,
                () -> merchantListCmd.validate(new HashMap<>()));
        assertEquals(403, e.getCode());
        assertTrue(e.getMessage().contains("后台账号"));
    }

    @Test
    void shouldIgnoreTenantIdFromParams() {
        loginBackend(SHOP_USER, TENANT_SHOP);
        Map<String, String> params = new HashMap<>();
        params.put("pageSize", "100");
        params.put("tenantId", String.valueOf(TENANT_OTHER));   // 恶意改参
        PageResult<?> page = (PageResult<?>) merchantListCmd.doCmd(params);

        assertFalse(containsId(page.getRecords(), otherOrderId), "tenantId 必须取自 token，不接受前端传参");
        assertTrue(containsId(page.getRecords(), memberOrderId));
    }

    // ---------- 工具 ----------

    private void loginBackend(long userId, long tenantId) {
        LoginUser user = new LoginUser();
        user.setUserId(userId);
        user.setTenantId(tenantId);
        user.setUserType("admin");
        user.setRoles(List.of("shop_admin"));
        UserContext.set(user);
        TenantContext.set(tenantId);
    }

    private Long insertOrder(String suffix, long tenantId, long userId, String userType) {
        TradeOrder order = new TradeOrder();
        order.setOrderNo("MERCH-" + suffix);
        order.setTenantId(tenantId);
        order.setUserId(userId);
        order.setUserType(userType);
        order.setTotalAmount(new BigDecimal("10.00"));
        order.setPayAmount(new BigDecimal("10.00"));
        order.setState("2000");
        orderMapper.insert(order);
        return order.getId();
    }

    private boolean containsId(List<?> records, Long id) {
        return records.stream().anyMatch(r -> r instanceof TradeOrder && id.equals(((TradeOrder) r).getId()));
    }
}
