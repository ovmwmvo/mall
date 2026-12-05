package com.mallpro.cmd.goods;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.mapper.GoodsSpuMapper;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【第8期 · 商品详情】完整版（买家端 Detail.vue 需要）
 *
 * 买家点商品卡片进详情页，按 id 查单个商品。
 * 不按租户隔离（买家看全部商户的商品，和 GoodsListCmd 一致）。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.GOODS_DETAIL, permission = "goods:list")
public class GoodsDetailCmd extends BaseCmd {

    private final GoodsSpuMapper goodsMapper;

    public GoodsDetailCmd(GoodsSpuMapper goodsMapper) {
        this.goodsMapper = goodsMapper;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLong(params, "spuId");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Long spuId = Long.valueOf(params.get("spuId"));
        GoodsSpu spu = goodsMapper.selectById(spuId);
        if (spu == null || (spu.getDeleted() != null && spu.getDeleted() == 1)
                || (spu.getStatus() != null && spu.getStatus() != 1)) {
            throw new BizException("商品不存在或已下架");
        }
        return spu;
    }
}
