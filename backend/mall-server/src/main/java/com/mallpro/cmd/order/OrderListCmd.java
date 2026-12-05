package com.mallpro.cmd.order;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.PageResult;
import com.mallpro.common.PageResultUtil;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【第5期 · 我的订单列表】
 *
 * 任务：分页查当前用户的订单。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.ORDER_LIST)，extends BaseCmd
 *      构造器注入 TradeOrderMapper。
 *   2. validate：requireLogin()
 *   3. doCmd：
 *        pageNum/pageSize 用 getOrDefault
 *        LambdaQueryWrapper<TradeOrder> w = new LambdaQueryWrapper<>();
 *        w.eq(TradeOrder::getUserId, UserContext.getUserId());   -- 只看自己的订单
 *        w.orderByDesc(TradeOrder::getId);                        -- 最新订单在前
 *        return PageResultUtil.of(orderMapper.selectPage(new Page<>(pageNum,pageSize), w));
 *
 * 注意：这里按 user_id 隔离（用户只看自己的订单），不按 tenant_id——
 * 订单是用户维度的私有数据，跨租户的同名用户也不会串（因为 user_id 是全局自增主键）。
 */
// TODO: 定义 OrderListCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.ORDER_LIST)
public class OrderListCmd extends BaseCmd {
    private TradeOrderMapper orderMapper;
    public OrderListCmd(TradeOrderMapper orderMapper) { this.orderMapper = orderMapper; }
    @Override
    public void validate(Map<String,String> params) {
        requireLogin();
    }

    public Object doCmd(Map<String,String> params) {
        long pageNum = Long.parseLong(params.getOrDefault("pageNum","1"));
        long pageSize = Long.parseLong(params.getOrDefault("pageSize","10"));
        LambdaQueryWrapper<TradeOrder> w = new LambdaQueryWrapper<>();
        w.eq(TradeOrder::getUserId, UserContext.getUserId());
        w.eq(TradeOrder::getUserType, userType());     // 后台/业主两套 ID 空间，必须带类型
        w.orderByDesc(TradeOrder::getId);
        return PageResultUtil.of(orderMapper.selectPage(new Page<>(pageNum,pageSize),w));
    }
}
