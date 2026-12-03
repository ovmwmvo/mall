package com.mallpro.cmd.order;

import com.mallpro.common.BizException;
import com.mallpro.entity.MemberAddress;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.MemberAddressMapper;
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
 * 【修改订单收货地址】核心不变量：
 *   1. 未发货（1000/2000）→ 快照四字段整体替换；
 *   2. 已发货（3000）→ 拒绝，快照不动；
 *   3. 别人的订单 / 别人的地址 → 404，不泄露存在性；
 *   4. admin token → validate 阶段 403；
 *   5. 无地址的老订单可以补挂。
 */
@SpringBootTest
class OrderUpdateAddressTest {

    private static final long MEMBER_A = 999101L;
    private static final long MEMBER_B = 999102L;
    private static final long TENANT = 1L;

    @Autowired private OrderUpdateAddressCmd cmd;
    @Autowired private OrderCancelCmd cancelCmd;
    @Autowired private TradeOrderMapper orderMapper;
    @Autowired private MemberAddressMapper addressMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long orderId;
    private Long addrA1;
    private Long addrA2;
    private Long addrB;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM member_address WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        addrA1 = insertAddress(MEMBER_A, "张三", "科技园南路88号").getId();
        addrA2 = insertAddress(MEMBER_A, "张三老家", "麓山南路1号").getId();
        addrB = insertAddress(MEMBER_B, "李四", "五一广场8号").getId();
    }

    @AfterEach
    void tearDown() {
        if (orderId != null) jdbcTemplate.update("DELETE FROM trade_order WHERE id = ?", orderId);
        jdbcTemplate.update("DELETE FROM member_address WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldReplaceSnapshotWhenUnpaid() {
        login(MEMBER_A);
        orderId = insertOrder("1000", addrA1);

        TradeOrder updated = (TradeOrder) cmd.doCmd(params(orderId, addrA2));
        assertEquals(addrA2, updated.getAddressId());
        assertEquals("张三老家", updated.getReceiver());
        assertEquals("广东省深圳市南山区麓山南路1号", updated.getAddressDetail());

        // 已支付（2000）也能改
        jdbcTemplate.update("UPDATE trade_order SET state='2000', pay_time=NOW() WHERE id=?", orderId);
        TradeOrder again = (TradeOrder) cmd.doCmd(params(orderId, addrA1));
        assertEquals("张三", again.getReceiver());
    }

    @Test
    void shouldRejectWhenShipped() {
        login(MEMBER_A);
        orderId = insertOrder("3000", addrA1);   // 已发货

        BizException e = assertThrows(BizException.class, () -> cmd.doCmd(params(orderId, addrA2)));
        assertEquals("订单已发货/已完成，不能修改收货地址", e.getMessage());

        TradeOrder db = orderMapper.selectById(orderId);
        assertEquals(addrA1, db.getAddressId());   // 快照原封不动
        assertEquals("张三", db.getReceiver());
    }

    @Test
    void shouldRejectOthersOrderAndOthersAddress() {
        orderId = insertOrder("1000", addrA1);

        // B 改 A 的订单 → 订单不存在
        login(MEMBER_B);
        BizException e1 = assertThrows(BizException.class, () -> cmd.doCmd(params(orderId, addrB)));
        assertEquals(404, e1.getCode());

        // A 用 B 的地址 → 地址不存在
        login(MEMBER_A);
        BizException e2 = assertThrows(BizException.class, () -> cmd.doCmd(params(orderId, addrB)));
        assertEquals(404, e2.getCode());
        assertEquals("张三", orderMapper.selectById(orderId).getReceiver());
    }

    @Test
    void shouldAllowAttachingAddressToOldOrder() {
        login(MEMBER_A);
        orderId = insertOrder("1000", null);      // 老流程：下单没挂地址

        TradeOrder updated = (TradeOrder) cmd.doCmd(params(orderId, addrA1));
        assertEquals(addrA1, updated.getAddressId());
        assertEquals("张三", updated.getReceiver());
        assertEquals("广东省深圳市南山区科技园南路88号", updated.getAddressDetail());
    }

    /**
     * 【边界问答】老订单补挂的地址会不会被"重复覆盖"？
     * 结论：同 addressId 重复调用是幂等效果（每次写同样的快照，数据不变）；
     * 支付/发货的状态流转（transition）只动 state + 时间列，不碰地址四字段；
     * 只有显式再传一个不同的 addressId 才会整体替换——这是设计，不是意外覆盖。
     */
    @Test
    void shouldNotOverwriteAttachedAddressByRepeatedCallsOrStateTransitions() {
        login(MEMBER_A);
        orderId = insertOrder("1000", null);             // 老订单：下单没挂地址

        cmd.doCmd(params(orderId, addrA1));             // 补挂
        TradeOrder first = orderMapper.selectById(orderId);
        cmd.doCmd(params(orderId, addrA1));             // 重复点保存 ×2
        cmd.doCmd(params(orderId, addrA1));
        TradeOrder afterRepeat = orderMapper.selectById(orderId);
        assertEquals(first.getAddressId(), afterRepeat.getAddressId());
        assertEquals(first.getReceiver(), afterRepeat.getReceiver());
        assertEquals(first.getAddressDetail(), afterRepeat.getAddressDetail());

        // 支付 + 发货的状态流转不能把补挂的地址冲掉
        assertEquals(1, orderMapper.transition(orderId, "1000", "2000", MEMBER_A, "member"));
        assertEquals(1, orderMapper.transition(orderId, "2000", "3000", MEMBER_A, "member"));
        TradeOrder shipped = orderMapper.selectById(orderId);
        assertEquals(first.getAddressId(), shipped.getAddressId());
        assertEquals("张三", shipped.getReceiver());
        assertEquals(first.getAddressDetail(), shipped.getAddressDetail());

        // 发货后任何补挂/改址请求都被挡，快照原封不动
        assertThrows(BizException.class, () -> cmd.doCmd(params(orderId, addrA2)));
        assertEquals("张三", orderMapper.selectById(orderId).getReceiver());
    }

    /**
     * 【边界问答】改地址后能不能直接取消订单？
     * 结论：能——取消走 transition(1000→5000)，只校验状态，不看地址字段。
     * 但注意：已支付(2000)改地址后不能取消，这是状态机本来的规则，与地址无关；
     * 取消后(5000)也不能再改地址。
     */
    @Test
    void shouldCancelAfterAddressUpdateWhenStillUnpaid() {
        login(MEMBER_A);
        orderId = insertOrder("1000", addrA1);
        cmd.doCmd(params(orderId, addrA2));             // 先改地址

        Map<String, String> cancelParams = new HashMap<>();
        cancelParams.put("id", String.valueOf(orderId));
        assertEquals("订单已取消", cancelCmd.doCmd(cancelParams));

        TradeOrder cancelled = orderMapper.selectById(orderId);
        assertEquals("5000", cancelled.getState());
        assertEquals(addrA2, cancelled.getAddressId());  // 快照留着，取消不抹地址
        assertEquals("张三老家", cancelled.getReceiver());
        BizException e = assertThrows(BizException.class, () -> cmd.doCmd(params(orderId, addrA1)));
        assertEquals("订单已取消，不能修改收货地址", e.getMessage());
    }

    @Test
    void shouldRejectCancelAfterAddressUpdateWhenPaid() {
        login(MEMBER_A);
        orderId = insertOrder("2000", addrA1);          // 已支付
        cmd.doCmd(params(orderId, addrA2));             // 已支付仍可改地址

        Map<String, String> cancelParams = new HashMap<>();
        cancelParams.put("id", String.valueOf(orderId));
        BizException e = assertThrows(BizException.class, () -> cancelCmd.doCmd(cancelParams));
        assertEquals("只有待支付订单能取消", e.getMessage());
        assertEquals("2000", orderMapper.selectById(orderId).getState());
    }

    @Test
    void shouldBlockAdminToken() {
        LoginUser admin = new LoginUser();
        admin.setUserId(1L);
        admin.setTenantId(0L);
        admin.setUserType("admin");
        admin.setRoles(List.of("super_admin"));
        UserContext.set(admin);
        TenantContext.set(0L);

        BizException e = assertThrows(BizException.class, () -> cmd.validate(params(1L, 1L)));
        assertEquals(403, e.getCode());
    }

    // ---------- 工具 ----------

    private Long insertOrder(String state, Long addressId) {
        TradeOrder order = new TradeOrder();
        order.setTenantId(TENANT);
        order.setOrderNo(UUID.randomUUID().toString().replace("-", ""));
        order.setUserId(MEMBER_A);
        order.setUserType("member");
        order.setAddressId(addressId);
        if (addressId != null) { order.setReceiver("张三"); order.setPhone("13800001111");
            order.setAddressDetail("广东省深圳市南山区科技园南路88号"); }
        order.setTotalAmount(new BigDecimal("1.00"));
        order.setPayAmount(new BigDecimal("1.00"));
        order.setState(state);
        orderMapper.insert(order);
        return order.getId();
    }

    private MemberAddress insertAddress(long userId, String receiver, String detail) {
        MemberAddress address = new MemberAddress();
        address.setTenantId(TENANT);
        address.setUserId(userId);
        address.setReceiver(receiver);
        address.setPhone("13800001111");
        address.setProvince(userId == MEMBER_A ? "广东省" : "湖南省");
        address.setCity(userId == MEMBER_A ? "深圳市" : "长沙市");
        address.setDistrict(userId == MEMBER_A ? "南山区" : "岳麓区");
        address.setDetail(detail);
        address.setIsDefault(0);
        addressMapper.insert(address);
        return address;
    }

    private Map<String, String> params(Long orderId, Long addressId) {
        Map<String, String> p = new HashMap<>();
        p.put("id", String.valueOf(orderId));
        p.put("addressId", String.valueOf(addressId));
        return p;
    }

    private void login(long userId) {
        LoginUser user = new LoginUser();
        user.setUserId(userId);
        user.setTenantId(TENANT);
        user.setUserType("member");
        user.setRoles(List.of("member"));
        UserContext.set(user);
        TenantContext.set(TENANT);
    }
}
