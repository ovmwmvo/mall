package com.mallpro.cmd.order;

import com.mallpro.common.BizException;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.entity.MemberAddress;
import com.mallpro.entity.TradeCart;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.GoodsSpuMapper;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.mapper.TradeCartMapper;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【下单挂收货地址】核心不变量：
 *   1. 传自己的 addressId → 订单落引用 + 三字段快照 + 购物车清空；
 *   2. 传别人的 addressId → 404「收货地址不存在」，事务回滚（库存、购物车都不动）；
 *   3. 不传 addressId → 老流程照常（秒杀单/无地址压测兼容）；
 *   4. 快照与地址解耦：地址以后改删，订单快照不变。
 */
@SpringBootTest
class OrderCreateAddressTest {

    private static final long MEMBER_A = 999101L;   // 独立 user_id，避开真实业主
    private static final long MEMBER_B = 999102L;
    private static final long TENANT = 1L;

    @Autowired private OrderCreateCmd createCmd;
    @Autowired private TradeCartMapper cartMapper;
    @Autowired private TradeOrderMapper orderMapper;
    @Autowired private GoodsSpuMapper goodsMapper;
    @Autowired private MemberAddressMapper addressMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Long spuId;
    private Long orderId;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM trade_order WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        jdbcTemplate.update("DELETE FROM trade_order_item WHERE order_id NOT IN (SELECT id FROM trade_order)");
        jdbcTemplate.update("DELETE FROM trade_cart WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        jdbcTemplate.update("DELETE FROM member_address WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);

        GoodsSpu spu = new GoodsSpu();
        spu.setTenantId(TENANT);
        spu.setName("下单挂地址测试商品");
        spu.setSubtitle("test");
        spu.setPrice(new BigDecimal("9.90"));
        spu.setStock(100);
        spu.setStatus(1);
        goodsMapper.insert(spu);
        spuId = spu.getId();
    }

    @AfterEach
    void tearDown() {
        if (orderId != null) jdbcTemplate.update("DELETE FROM trade_order WHERE id = ?", orderId);
        if (orderId != null) jdbcTemplate.update("DELETE FROM trade_order_item WHERE order_id = ?", orderId);
        if (spuId != null) jdbcTemplate.update("DELETE FROM goods_spu WHERE id = ?", spuId);
        jdbcTemplate.update("DELETE FROM trade_cart WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        jdbcTemplate.update("DELETE FROM member_address WHERE user_id IN (?, ?)", MEMBER_A, MEMBER_B);
        UserContext.clear();
        TenantContext.clear();
    }

    @Test
    void shouldSnapshotAddressOnCreate() {
        login(MEMBER_A);
        addCart(MEMBER_A);
        MemberAddress address = insertAddress(MEMBER_A);

        Map<String, String> params = new HashMap<>();
        params.put("addressId", String.valueOf(address.getId()));
        TradeOrder order = (TradeOrder) createCmd.doCmd(params);
        orderId = order.getId();

        // 引用 + 三字段快照都落了
        TradeOrder db = orderMapper.selectById(orderId);
        assertEquals(address.getId(), db.getAddressId());
        assertEquals("张三", db.getReceiver());
        assertEquals("13800001111", db.getPhone());
        assertEquals("广东省深圳市南山区科技园南路88号", db.getAddressDetail());

        // 下单清购物车
        assertTrue(cartMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.
                LambdaQueryWrapper<TradeCart>().eq(TradeCart::getUserId, MEMBER_A)).isEmpty());

        // 快照解耦：地址改了，订单快照不变
        address.setReceiver("改名了");
        address.setDetail("别的街道1号");
        addressMapper.updateById(address);
        assertEquals("张三", orderMapper.selectById(orderId).getReceiver());
        assertEquals("广东省深圳市南山区科技园南路88号",
                orderMapper.selectById(orderId).getAddressDetail());
    }

    @Test
    void shouldRejectOthersAddressAndRollback() {
        login(MEMBER_A);
        addCart(MEMBER_A);
        MemberAddress bAddress = insertAddress(MEMBER_B);   // B 的地址

        Map<String, String> params = new HashMap<>();
        params.put("addressId", String.valueOf(bAddress.getId()));
        BizException e = assertThrows(BizException.class, () -> createCmd.doCmd(params));
        assertEquals(404, e.getCode());

        // 事务回滚：库存没扣、购物车没清、订单没建
        assertEquals(100, goodsMapper.selectById(spuId).getStock());
        assertEquals(1, cartMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.
                LambdaQueryWrapper<TradeCart>().eq(TradeCart::getUserId, MEMBER_A)).size());
        List<TradeOrder> orders = orderMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.
                LambdaQueryWrapper<TradeOrder>().eq(TradeOrder::getUserId, MEMBER_A));
        assertTrue(orders.isEmpty());
    }

    @Test
    void shouldCreateWithoutAddress() {
        login(MEMBER_A);
        addCart(MEMBER_A);

        TradeOrder order = (TradeOrder) createCmd.doCmd(new HashMap<>());   // 不传 addressId
        orderId = order.getId();
        assertNull(order.getReceiver());
        assertNull(order.getAddressId());
        assertNull(orderMapper.selectById(orderId).getAddressDetail());
    }

    @Test
    void shouldRejectMalformedAddressId() {
        login(MEMBER_A);
        Map<String, String> params = new HashMap<>();
        params.put("addressId", "abc");
        BizException e = assertThrows(BizException.class, () -> createCmd.validate(params));
        assertEquals(500, e.getCode());    // BizException 默认 code
    }

    // ---------- 工具 ----------

    private void addCart(long userId) {
        TradeCart cart = new TradeCart();
        cart.setTenantId(TENANT);
        cart.setUserId(userId);
        cart.setSpuId(spuId);
        cart.setQuantity(1);
        cartMapper.insert(cart);
    }

    private MemberAddress insertAddress(long userId) {
        MemberAddress address = new MemberAddress();
        address.setTenantId(TENANT);
        address.setUserId(userId);
        address.setReceiver("张三");
        address.setPhone("13800001111");
        address.setProvince("广东省");
        address.setCity("深圳市");
        address.setDistrict("南山区");
        address.setDetail("科技园南路88号");
        address.setIsDefault(1);
        addressMapper.insert(address);
        return address;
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
