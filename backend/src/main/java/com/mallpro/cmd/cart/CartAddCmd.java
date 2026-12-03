package com.mallpro.cmd.cart;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.entity.TradeCart;
import com.mallpro.mapper.GoodsSpuMapper;
import com.mallpro.mapper.TradeCartMapper;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【第5期 · 加入购物车】
 *
 * 任务：同一用户同一商品累加数量，没有就新建。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.CART_ADD)，extends BaseCmd
 *      构造器注入 TradeCartMapper 和 GoodsSpuMapper。
 *   2. validate：requireLong(params, "spuId"); requireLong(params, "quantity")。
 *   3. doCmd：
 *        Long spuId = Long.valueOf(params.get("spuId"));
 *        int quantity = Integer.parseInt(params.get("quantity"));
 *        Long userId = UserContext.getUserId();
 *
 *        // 查商品是否存在、是否上架
 *        GoodsSpu spu = goodsMapper.selectById(spuId);
 *        if (spu == null || spu.getStatus() != 1) throw new BizException("商品不存在或已下架");
 *        // 查购物车是否已有这条
 *        LambdaQueryWrapper<TradeCart> w = new LambdaQueryWrapper<>();
 *        w.eq(TradeCart::getUserId, userId).eq(TradeCart::getSpuId, spuId);
 *        TradeCart cart = cartMapper.selectOne(w);
 *
 *        if (cart == null) {                              // 没有 → 新增
 *          cart = new TradeCart();
 *          cart.setTenantId(TenantContext.get());
 *          cart.setUserId(userId);
 *          cart.setSpuId(spuId);
 *          cart.setQuantity(quantity);
 *          cartMapper.insert(cart);
 *        } else {                                          // 有 → 累加
 *          cart.setQuantity(cart.getQuantity() + quantity);
 *          cartMapper.updateById(cart);
 *        }
 *        return "已加入购物车";
 *
 * 注意：这里不检查库存是否够——下单时才会真正扣库存并检查。
 * 购物车只是"想买"，不是"占了库存"。
 */
// TODO: 定义 CartAddCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.CART_ADD)
public class CartAddCmd extends BaseCmd {
    private TradeCartMapper cartMapper;
    private GoodsSpuMapper goodsMapper;

    public CartAddCmd(TradeCartMapper cartMapper, GoodsSpuMapper goodsMapper) {
        this.cartMapper = cartMapper;
        this.goodsMapper = goodsMapper;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLong(params, "spuId");
        requireLong(params, "quantity");
    }

    public Object doCmd(Map<String, String> params) {
        Long spuId = Long.valueOf(params.get("spuId"));
        int quantity = Integer.valueOf(params.get("quantity"));
        Long userId = UserContext.getUserId();

        GoodsSpu spu = goodsMapper.selectById(spuId);
        if (spu == null || spu.getStatus() != 1) throw new BizException("商品不存在或已下架");
        Long tenantId = TenantContext.get() == null ? 0L : TenantContext.get();
        // 必须查包括逻辑删除的行：唯一键 (tenant_id,user_id,spu_id) 不区分 deleted，
        // 下单后旧购物车行 deleted=1 但仍占着唯一键，直接 insert 会报约束冲突。
        TradeCart cart = cartMapper.findAnyIncludingDeleted(tenantId, userId, spuId);

        if (cart == null) {
            cart = new TradeCart();
            cart.setTenantId(tenantId);
            cart.setUserId(userId);
            cart.setSpuId(spuId);
            cart.setQuantity(quantity);
            cartMapper.insert(cart);
        } else if (cart.getDeleted() != null && cart.getDeleted() == 1) {
            // 复活旧行：新一轮加购从 0 开始，不继承上次已下单的数量
            cartMapper.revive(cart.getId(), quantity);
        } else {
            cart.setQuantity(cart.getQuantity() + quantity);
            cartMapper.updateById(cart);
        }
        return "已加入购物车";
    }
}
