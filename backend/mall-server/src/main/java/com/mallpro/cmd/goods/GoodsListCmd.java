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
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【第5期 · 商品列表】
 *
 * 任务：分页查上架商品，给前端商品页展示。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.GOODS_LIST, permission = "goods:list")
 *      extends BaseCmd，构造器注入 GoodsSpuMapper。
 *   2. validate：requireLogin()（商城也要求登录，简化）。
 *   3. doCmd：
 *        pageNum/pageSize 用 getOrDefault("pageNum","1") / ("pageSize","10")
 *        LambdaQueryWrapper<GoodsSpu> w = new LambdaQueryWrapper<>();
 *        w.eq(GoodsSpu::getStatus, 1);                          -- 只查上架的
 *        if (params.get("name") 非空) w.like(GoodsSpu::getName, ...)
 *        w.orderByAsc(GoodsSpu::getId)
 *        return PageResultUtil.of(goodsMapper.selectPage(new Page<>(pageNum,pageSize), w));
 *
 * 注意：这里**不加 tenant_id 隔离**——电商场景下买家看所有商户的商品。
 * 这和后台管理（用户/角色按租户隔离）不同：后台是管理自己租户的数据，
 * 商城是浏览所有商户的商品。这是业务场景决定数据可见性。
 */
// TODO: 定义 GoodsListCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.GOODS_LIST,permission = "goods:list")
public class GoodsListCmd extends BaseCmd {
    private GoodsSpuMapper goodsSpuMapper;
    public GoodsListCmd(GoodsSpuMapper goodsSpuMapper) {this.goodsSpuMapper=goodsSpuMapper;}

    @Override
    public void validate(Map<String,String>params) {
        requireLogin();
    }

    public Object doCmd(Map<String,String>params) {
        long pageNum = Long.parseLong(params.getOrDefault("pageNum","1"));
        long pageSize = Long.parseLong(params.getOrDefault("pageSize","10"));
        LambdaQueryWrapper<GoodsSpu> w = new LambdaQueryWrapper<>();
        w.eq(GoodsSpu::getStatus,1);
        String name = params.get("name");
        if (name != null && !name.isBlank()) {
            w.like(GoodsSpu::getName, name);
        }
        w.orderByAsc(GoodsSpu::getId);
        return PageResultUtil.of(goodsSpuMapper.selectPage(new Page<>(pageNum,pageSize),w));

    }
}
