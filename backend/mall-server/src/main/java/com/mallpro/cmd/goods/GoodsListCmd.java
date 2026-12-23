package com.mallpro.cmd.goods;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.PageResult;
import com.mallpro.common.PageResultUtil;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.mapper.GoodsSpuMapper;
import com.mallpro.search.GoodsSearchService;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【第5期 · 商品列表】
 * 任务：分页查上架商品，给前端商品页展示。
 * 注意：这里**不加 tenant_id 隔离**——电商场景下买家看所有商户的商品。
 * 这和后台管理（用户/角色按租户隔离）不同：后台是管理自己租户的数据，
 * 商城是浏览所有商户的商品。这是业务场景决定数据可见性。
 */
// TODO: 定义 GoodsListCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.GOODS_LIST,permission = "goods:list")
public class GoodsListCmd extends BaseCmd {
    private final GoodsSpuMapper goodsSpuMapper;
    private final GoodsSearchService goodsSearchService;

    public GoodsListCmd(GoodsSpuMapper goodsSpuMapper, GoodsSearchService goodsSearchService) {
        this.goodsSpuMapper = goodsSpuMapper;
        this.goodsSearchService = goodsSearchService;
    }

    @Override
    public void validate(Map<String,String>params) {
        requireLogin();
        // 【P2 参数校验】分页参数走注解：pageSize 1~100，堵住超大分页。
        checkBean(params, com.mallpro.validation.req.PageReq.class);
    }

    public Object doCmd(Map<String,String>params) {
        long pageNum = Long.parseLong(params.getOrDefault("pageNum","1"));
        long pageSize = Long.parseLong(params.getOrDefault("pageSize","10"));
        String name = params.get("name");

        // 【ES 搜索】优先走 ES；ES 关闭或不可用时自动降级回 MySQL，前端无感知
        var esResult = goodsSearchService.search(pageNum, pageSize, name);
        if (esResult.isPresent()) {
            return esResult.get();
        }

        LambdaQueryWrapper<GoodsSpu> w = new LambdaQueryWrapper<>();
        w.eq(GoodsSpu::getStatus,1);
        if (name != null && !name.isBlank()) {
            w.like(GoodsSpu::getName, name);
        }
        w.orderByAsc(GoodsSpu::getId);
        return PageResultUtil.of(goodsSpuMapper.selectPage(new Page<>(pageNum,pageSize),w));
    }
}
