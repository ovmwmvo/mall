package com.mallpro.cmd.order;

import com.mallpro.cmd.address.AddressDetailCmd;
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
 * 【越权/资源不存在 → 语义错误码】改造 ③ 的回归。
 *
 * 原来这些场景一律抛 `new BizException(msg)`（默认 code=500），
 * 前端拿到「500」分不清是系统炸了还是自己越权/点了不该点的按钮。
 * 现在的约定：
 *   404 = 资源不存在或不是你的（不区分，防 id 枚举）
 *   409 = 资源是你的，但当前状态不允许这个操作
 * 只有真正的系统异常才保留 500。
 */
@SpringBootTest
class OrderOwnershipErrorCodeTest {

    private static final long MEMBER_A = 999201L;
    private static final long MEMBER_B = 999202L;
    private static final long TENANT = 1L;
    private static final long OTHER_TENANT = 999L;

    @Autowired private OrderDetailCmd detailCmd;
    @Autowired private OrderPayCmd payCmd;
    @Autowired private OrderFinishCmd finishCmd;
    @Autowired private OrderCancelCmd cancelCmd;
    @Autowired private OrderDeliverCmd deliverCmd;
    @Autowired private AddressDetailCmd addressDetailCmd;
    @Autowired private TradeOrderMapper orderMapper;
    @Autowired private MemberAddressMapper addressMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long orderA;
    private Long orderB;
    private Long addressB;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM trade_order WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        jdbcTemplate.update("DELETE FROM member_address WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        orderA = insertOrder(MEMBER_A, TENANT, "1000");
        orderB = insertOrder(MEMBER_B, TENANT, "1000");
        addressB = insertAddress(MEMBER_B);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM trade_order WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        jdbcTemplate.update("DELETE FROM member_address WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        UserContext.clear();
        TenantContext.clear();
    }

    // ---------- 订单明细 ----------

    @Test
    void detailOfOthersOrderReturns404() {
        loginMember(MEMBER_A, TENANT);
        BizException e = assertThrows(BizException.class, () -> detailCmd.doCmd(idParams(orderB)));
        assertEquals(404, e.getCode());
        assertEquals("订单不存在或不是你的", e.getMessage());
    }

    @Test
    void detailOfMissingOrderReturns404() {
        loginMember(MEMBER_A, TENANT);
        BizException e = assertThrows(BizException.class, () -> detailCmd.doCmd(idParams(99999999L)));
        assertEquals(404, e.getCode());
    }

    // ---------- 支付 ----------

    @Test
    void payOthersOrderReturns404AndStateUnchanged() {
        loginMember(MEMBER_A, TENANT);
        BizException e = assertThrows(BizException.class, () -> payCmd.doCmd(idParams(orderB)));
        assertEquals(404, e.getCode());
        assertEquals("订单不存在或不是你的", e.getMessage());
        assertEquals("1000", orderMapper.selectById(orderB).getState());   // 别人的单没被动
    }

    @Test
    void payOwnAlreadyPaidReturns409() {
        loginMember(MEMBER_A, TENANT);
        jdbcTemplate.update("UPDATE trade_order SET state='2000' WHERE id=?", orderA);
        BizException e = assertThrows(BizException.class, () -> payCmd.doCmd(idParams(orderA)));
        assertEquals(409, e.getCode());
        assertEquals("订单状态不是待支付，无法支付", e.getMessage());
    }

    // ---------- 完成 ----------

    @Test
    void finishOthersOrderReturns404() {
        loginMember(MEMBER_A, TENANT);
        BizException e = assertThrows(BizException.class, () -> finishCmd.doCmd(idParams(orderB)));
        assertEquals(404, e.getCode());
    }

    @Test
    void finishOwnUnshippedReturns409() {
        loginMember(MEMBER_A, TENANT);
        jdbcTemplate.update("UPDATE trade_order SET state='2000' WHERE id=?", orderA);
        BizException e = assertThrows(BizException.class, () -> finishCmd.doCmd(idParams(orderA)));
        assertEquals(409, e.getCode());
        assertEquals("订单状态不是已发货，无法完成", e.getMessage());
    }

    // ---------- 取消 ----------

    @Test
    void cancelOthersOrderReturns404() {
        loginMember(MEMBER_A, TENANT);
        BizException e = assertThrows(BizException.class, () -> cancelCmd.doCmd(idParams(orderB)));
        assertEquals(404, e.getCode());
    }

    @Test
    void cancelOwnPaidReturns409KeepingLegacyMessage() {
        loginMember(MEMBER_A, TENANT);
        jdbcTemplate.update("UPDATE trade_order SET state='2000' WHERE id=?", orderA);
        BizException e = assertThrows(BizException.class, () -> cancelCmd.doCmd(idParams(orderA)));
        assertEquals(409, e.getCode());
        assertEquals("只有待支付订单能取消", e.getMessage());   // 前端/老测试依赖这句文案
    }

    // ---------- 发货（按租户归属） ----------

    @Test
    void deliverOtherTenantOrderReturns404() {
        loginAdmin(88L, OTHER_TENANT);
        BizException e = assertThrows(BizException.class, () -> deliverCmd.doCmd(idParams(orderA)));
        assertEquals(404, e.getCode());
        assertEquals("订单不存在或不属于本商户", e.getMessage());
        assertEquals("1000", orderMapper.selectById(orderA).getState());
    }

    @Test
    void deliverOwnTenantWrongStateReturns409() {
        loginAdmin(88L, TENANT);
        jdbcTemplate.update("UPDATE trade_order SET state='1000' WHERE id=?", orderA);  // 待支付不能发货
        BizException e = assertThrows(BizException.class, () -> deliverCmd.doCmd(idParams(orderA)));
        assertEquals(409, e.getCode());
        assertEquals("订单状态不是已支付，无法发货", e.getMessage());
    }

    @Test
    void deliverOwnTenantPaidOrderSucceeds() {
        loginAdmin(88L, TENANT);
        jdbcTemplate.update("UPDATE trade_order SET state='2000' WHERE id=?", orderA);
        assertEquals("发货成功", deliverCmd.doCmd(idParams(orderA)));
        assertEquals("3000", orderMapper.selectById(orderA).getState());
    }

    // ---------- 地址归属 ----------

    @Test
    void addressOfOthersReturns404() {
        loginMember(MEMBER_A, TENANT);
        Map<String, String> p = new HashMap<>();
        p.put("id", String.valueOf(addressB));
        BizException e = assertThrows(BizException.class, () -> addressDetailCmd.doCmd(p));
        assertEquals(404, e.getCode());
        assertEquals("地址不存在", e.getMessage());
    }

    // ---------- 工具 ----------

    private Long insertOrder(long userId, long tenantId, String state) {
        TradeOrder order = new TradeOrder();
        order.setTenantId(tenantId);
        order.setOrderNo(UUID.randomUUID().toString().replace("-", ""));
        order.setUserId(userId);
        order.setUserType("member");
        order.setTotalAmount(new BigDecimal("1.00"));
        order.setPayAmount(new BigDecimal("1.00"));
        order.setState(state);
        orderMapper.insert(order);
        return order.getId();
    }

    private Long insertAddress(long userId) {
        MemberAddress address = new MemberAddress();
        address.setTenantId(TENANT);
        address.setUserId(userId);
        address.setReceiver("李四");
        address.setPhone("13800002222");
        address.setProvince("湖南省");
        address.setCity("长沙市");
        address.setDistrict("岳麓区");
        address.setDetail("五一广场8号");
        address.setIsDefault(0);
        addressMapper.insert(address);
        return address.getId();
    }

    private Map<String, String> idParams(Long id) {
        Map<String, String> p = new HashMap<>();
        p.put("id", String.valueOf(id));
        return p;
    }

    private void loginMember(long userId, long tenantId) {
        LoginUser user = new LoginUser();
        user.setUserId(userId);
        user.setTenantId(tenantId);
        user.setUserType("member");
        user.setRoles(List.of("member"));
        UserContext.set(user);
        TenantContext.set(tenantId);
    }

    private void loginAdmin(long userId, long tenantId) {
        LoginUser user = new LoginUser();
        user.setUserId(userId);
        user.setTenantId(tenantId);
        user.setUserType("admin");
        user.setRoles(List.of("tenant_admin"));
        UserContext.set(user);
        TenantContext.set(tenantId);
    }
}
