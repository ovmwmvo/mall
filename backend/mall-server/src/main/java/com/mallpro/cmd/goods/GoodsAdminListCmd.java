package com.mallpro.cmd.goods;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.PageResultUtil;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.GoodsSpu;
import com.mallpro.mapper.GoodsSpuMapper;
import com.mallpro.search.GoodsSearchService;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【后台商品管理列表】支持 status=1(上架) / 0(下架) / all(全部) 筛选商品。
 *
 * 与买家入口 goods:list 分开：后者锁死 status=1，买家即使伪造 status=all
 * 也看不到下架商品。权限码复用 goods:list，ES 优先、异常降级 MySQL 与列表页一致。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.GOODS_ADMIN_LIST, permission = "goods:list")
public class GoodsAdminListCmd extends BaseCmd {

    private final GoodsSpuMapper goodsSpuMapper;
    private final GoodsSearchService goodsSearchService;

    public GoodsAdminListCmd(GoodsSpuMapper goodsSpuMapper, GoodsSearchService goodsSearchService) {
        this.goodsSpuMapper = goodsSpuMapper;
        this.goodsSearchService = goodsSearchService;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLogin();
        checkBean(params, com.mallpro.validation.req.PageReq.class);
        String status = params.get("status");
        if (status != null && !status.isBlank()
                && !"1".equals(status) && !"0".equals(status) && !"all".equals(status)) {
            throw new BizException(400, "status 只能是 1(上架) / 0(下架) / all(全部)");
        }
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long pageNum = Long.parseLong(params.getOrDefault("pageNum", "1"));
        long pageSize = Long.parseLong(params.getOrDefault("pageSize", "10"));
        String name = params.get("name");
        String status = params.getOrDefault("status", "1");
        if (status.isBlank()) status = "1";

        var esResult = goodsSearchService.searchWithStatus(pageNum, pageSize, name, status);
        if (esResult.isPresent()) {
            return esResult.get();
        }

        LambdaQueryWrapper<GoodsSpu> w = new LambdaQueryWrapper<>();
        if (!"all".equals(status)) {
            w.eq(GoodsSpu::getStatus, Integer.parseInt(status));
        }
        if (name != null && !name.isBlank()) {
            w.like(GoodsSpu::getName, name);
        }
        w.orderByAsc(GoodsSpu::getId);
        return PageResultUtil.of(goodsSpuMapper.selectPage(new Page<>(pageNum, pageSize), w));
    }
}
