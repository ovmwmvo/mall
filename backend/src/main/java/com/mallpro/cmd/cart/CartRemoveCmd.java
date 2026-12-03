package com.mallpro.cmd.cart;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.TradeCart;
import com.mallpro.mapper.TradeCartMapper;
import com.mallpro.security.UserContext;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【第8期 · 删购物车项】完整版
 *
 * 逻辑删除（deleted=1），不是物理删——数据还在。
 * 注意唯一键 (tenant_id,user_id,spu_id) 不区分 deleted，
 * 所以 CartAddCmd 里做了"复活旧行"处理，这里只需 UPDATE deleted=1。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.CART_REMOVE)
public class CartRemoveCmd extends BaseCmd {

    private final TradeCartMapper cartMapper;

    public CartRemoveCmd(TradeCartMapper cartMapper) {
        this.cartMapper = cartMapper;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLong(params, "id");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Long id = Long.valueOf(params.get("id"));
        Long tenantId = TenantContext.get() == null ? 0L : TenantContext.get();

        LambdaQueryWrapper<TradeCart> w = new LambdaQueryWrapper<>();
        w.eq(TradeCart::getId, id)
         .eq(TradeCart::getUserId, UserContext.getUserId())   // 只能删自己的
         .eq(TradeCart::getTenantId, tenantId);
        // 全局配了 logic-delete-field: deleted，所以 delete() 会自动生成
        // UPDATE ... SET deleted=1，而不是物理 DELETE。
        // 不能用 update(entity, wrapper) 设 deleted——逻辑删除字段不进 SET 子句，
        // 会生成没有 SET 的非法 SQL。
        int affected = cartMapper.delete(w);
        return affected > 0 ? "已删除" : "购物车项不存在";
    }
}
