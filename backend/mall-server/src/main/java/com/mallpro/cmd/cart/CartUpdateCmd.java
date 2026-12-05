package com.mallpro.cmd.cart;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.entity.TradeCart;
import com.mallpro.mapper.TradeCartMapper;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【第8期 · 改购物车数量】完整版
 *
 * 买家在购物车里改数量（前端暂未开放，接口先备好）。
 * 归属校验：只能改自己的购物车项（user_id 条件）。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.CART_UPDATE)
public class CartUpdateCmd extends BaseCmd {

    private final TradeCartMapper cartMapper;

    public CartUpdateCmd(TradeCartMapper cartMapper) {
        this.cartMapper = cartMapper;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLong(params, "id");
        requireLong(params, "quantity");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Long id = Long.valueOf(params.get("id"));
        int quantity = Integer.parseInt(params.get("quantity"));
        if (quantity < 1) throw new BizException("数量至少为 1");

        Long tenantId = TenantContext.get() == null ? 0L : TenantContext.get();
        LambdaQueryWrapper<TradeCart> w = new LambdaQueryWrapper<>();
        w.eq(TradeCart::getId, id)
         .eq(TradeCart::getUserId, UserContext.getUserId())
         .eq(TradeCart::getTenantId, tenantId)
         .eq(TradeCart::getDeleted, 0);

        TradeCart update = new TradeCart();
        update.setQuantity(quantity);
        int affected = cartMapper.update(update, w);
        if (affected == 0) throw new BizException("购物车项不存在");
        return "数量已更新";
    }
}
