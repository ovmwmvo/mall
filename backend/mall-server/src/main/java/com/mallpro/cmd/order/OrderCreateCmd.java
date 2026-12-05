package com.mallpro.cmd.order;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.entity.MemberAddress;
import com.mallpro.entity.TradeCart;
import com.mallpro.entity.TradeOrder;
import com.mallpro.entity.TradeOrderItem;
import com.mallpro.mapper.GoodsSpuMapper;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.mapper.TradeCartMapper;
import com.mallpro.mapper.TradeOrderItemMapper;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 【第5期 · 下单】★★ 整个交易域最核心的命令
 *
 * 任务：把购物车里的商品变成订单——扣库存 + 建订单 + 建明细 + 清购物车。
 *
 * 提示（doCmd 加 @Transactional，四步必须原子）：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.ORDER_CREATE)，extends BaseCmd
 *      构造器注入四个 Mapper：cartMapper / goodsMapper / orderMapper / itemMapper。
 *   2. validate：requireLogin()
 *   3. doCmd（@Transactional）：
 *        Long userId = UserContext.getUserId();
 *
 *        // ① 查购物车
 *        List<TradeCart> carts = cartMapper.selectList(
 *            new LambdaQueryWrapper<TradeCart>().eq(TradeCart::getUserId, userId));
 *        if (carts.isEmpty()) throw new BizException("购物车是空的");
 *
 *        // ② 算总价 + 逐件扣库存（原子条件更新）
 *        BigDecimal total = BigDecimal.ZERO;
 *        for (TradeCart cart : carts) {
 *            GoodsSpu spu = goodsMapper.selectById(cart.getSpuId());
 *            if (spu == null || spu.getStatus() != 1) throw new BizException("商品已下架");
 *            int affected = goodsMapper.deductStock(cart.getSpuId(), cart.getQuantity());
 *            if (affected == 0) throw new BizException("库存不足：" + spu.getName());
 *            total = total.add(spu.getPrice().multiply(BigDecimal.valueOf(cart.getQuantity())));
 *        }
 *
 *        // ③ 建订单主表
 *        TradeOrder order = new TradeOrder();
 *        order.setTenantId(TenantContext.get());
 *        order.setOrderNo(UUID.randomUUID().toString().replace("-", ""));  // 32位订单号
 *        order.setUserId(userId);
 *        order.setTotalAmount(total);
 *        order.setPayAmount(total);
 *        order.setState("1000");                    // 待支付
 *        orderMapper.insert(order);
 *
 *        // ④ 建订单明细（快照商品名和价格）+ 清购物车
 *        for (TradeCart cart : carts) {
 *            GoodsSpu spu = goodsMapper.selectById(cart.getSpuId());  // 注意：此时库存已扣，价格名不变
 *            TradeOrderItem item = new TradeOrderItem();
 *            item.setTenantId(TenantContext.get());
 *            item.setOrderId(order.getId());
 *            item.setSpuId(cart.getSpuId());
 *            item.setSpuName(spu.getName());
 *            item.setPrice(spu.getPrice());
 *            item.setQuantity(cart.getQuantity());
 *            itemMapper.insert(item);
 *        }
 *        cartMapper.delete(new LambdaQueryWrapper<TradeCart>().eq(TradeCart::getUserId, userId));
 *
 *        return order;
 *
 * 【三个必懂的设计点】
 *  A. @Transactional：扣库存→建订单→建明细→清购物车，任何一步失败全部回滚。
 *     没有事务的话，扣了库存但建订单失败 = 货没了订单也没了。
 *  B. deductStock 的 WHERE stock >= num：数据库层面原子扣减，防超卖。
 *     两个请求同时买最后 1 件，只有一个成功（影响行数 1 vs 0）。
 *  C. 订单明细存 spuName/price 快照：商品以后改名改价，历史订单不变。
 *
 * 【一个可以优化的点】
 *  上面循环里每件商品都 selectById 两次（扣库存前后），其实可以在第一次查的时候
 *  把 spu 存进 Map 复用。练习版先这样写，跑通后再优化。
 */
// TODO: 定义 OrderCreateCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.ORDER_CREATE)
public class OrderCreateCmd extends BaseCmd {
    private TradeCartMapper cartMapper;
    private TradeOrderMapper orderMapper;
    private TradeOrderItemMapper itemMapper;
    private GoodsSpuMapper goodsMapper;
    private MemberAddressMapper addressMapper;

    public OrderCreateCmd(TradeCartMapper cartMapper,TradeOrderMapper orderMapper,TradeOrderItemMapper itemMapper,GoodsSpuMapper goodsMapper,MemberAddressMapper addressMapper) {
        this.cartMapper = cartMapper;
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
        this.goodsMapper = goodsMapper;
        this.addressMapper = addressMapper;
    }
    @Override
    public void validate(Map<String,String> params){
        requireLogin();
        // addressId 可选（老流程/秒杀链路不传），传了必须是纯数字
        String addressId = params.get("addressId");
        if (addressId != null && !addressId.isBlank() && !addressId.matches("[0-9]+")) {
            throw new BizException("addressId 不合法");
        }
    }
    @Transactional
    public Object doCmd(Map<String,String> params) {
        Long userId = UserContext.getUserId();
        List<TradeCart>carts = cartMapper.selectList(
                new LambdaQueryWrapper<TradeCart>().eq(TradeCart::getUserId,userId));
        if (carts.isEmpty()) throw new BizException("购物车是空的");

        // 【C 端联动 · 收货地址快照】
        // addressId 可选：不传就是老流程（秒杀单、无地址压测脚本）；
        // 传了必须属于当前用户——按 id + userId 查 member_address，
        // 查不到统一报"收货地址不存在"，不区分"不存在/不是你的"（防枚举，M1 检查表第 2 条）。
        // 落库的是快照（receiver/phone/拼接地址文本），不是只存引用：
        // 地址以后被编辑或删除，历史订单的收货信息不变——和订单明细存 spuName/price 快照同一个道理。
        MemberAddress address = resolveAddress(params.get("addressId"), userId);
        BigDecimal total = BigDecimal.ZERO;
        Map<Long,GoodsSpu>spuMap = new HashMap<>();
        for(TradeCart cart:carts){
            GoodsSpu spu = goodsMapper.selectById(cart.getSpuId());
            spuMap.put(cart.getSpuId(),spu);
            if(spu == null || spu.getStatus() != 1)throw new BizException("商品已下架");
            int affected = goodsMapper.deductStock(cart.getSpuId(),cart.getQuantity());
            if (affected == 0)throw new BizException("库存不足："+spu.getName());
            total = total.add(spu.getPrice().multiply(new BigDecimal(cart.getQuantity())));
        }
        TradeOrder order = new TradeOrder();
        order.setTenantId(TenantContext.get());
        order.setOrderNo(UUID.randomUUID().toString().replace("-",""));
        order.setUserId(userId);
        order.setUserType(userType());   // 后台/业主两套 ID 空间，靠类型区分
        if (address != null) {
            order.setAddressId(address.getId());
            order.setReceiver(address.getReceiver());
            order.setPhone(address.getPhone());
            order.setAddressDetail(address.getProvince() + address.getCity()
                    + address.getDistrict() + address.getDetail());
        }
        order.setTotalAmount(total);
        order.setPayAmount(total);
        order.setState("1000");
        orderMapper.insert(order);

        for (TradeCart cart:carts){
            //GoodsSpu spu = goodsMapper.selectById(cart.getSpuId());
            GoodsSpu spu = spuMap.get(cart.getSpuId());
            TradeOrderItem item = new TradeOrderItem();
            item.setTenantId(TenantContext.get());
            item.setOrderId(order.getId());
            item.setSpuId(spu.getId());
            item.setSpuName(spu.getName());
            item.setPrice(spu.getPrice());
            item.setQuantity(cart.getQuantity());
            itemMapper.insert(item);
        }
        cartMapper.delete(new LambdaQueryWrapper<TradeCart>().eq(TradeCart::getUserId,userId));
        return order;
    }

    /** 解析收货地址：不传返回 null（兼容老流程）；传了校验归属，不是自己的统一 404。 */
    private MemberAddress resolveAddress(String addressIdRaw, Long userId) {
        if (addressIdRaw == null || addressIdRaw.isBlank()) return null;
        MemberAddress address = addressMapper.selectOne(
                new LambdaQueryWrapper<MemberAddress>()
                        .eq(MemberAddress::getId, Long.valueOf(addressIdRaw))
                        .eq(MemberAddress::getUserId, userId));
        if (address == null) {
            throw new BizException(404, "收货地址不存在");
        }
        return address;
    }
}
