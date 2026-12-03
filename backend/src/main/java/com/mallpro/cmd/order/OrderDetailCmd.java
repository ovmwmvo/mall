package com.mallpro.cmd.order;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.TradeOrderItemMapper;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【订单明细 · 查订单里买了什么】
 *
 * 任务：先校验订单归属（防越权），再查明细列表。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.ORDER_DETAIL)，extends BaseCmd
 *      构造器注入 TradeOrderMapper 和 TradeOrderItemMapper。
 *   2. validate：requireLong(params, "id")  —— 订单 id
 *   3. doCmd：
 *        Long id = Long.valueOf(params.get("id"));
 *
 *        // ① 归属校验：查订单，必须是当前用户的
 *        TradeOrder order = orderMapper.selectOne(
 *            new LambdaQueryWrapper<TradeOrder>()
 *                .eq(TradeOrder::getId, id)
 *                .eq(TradeOrder::getUserId, UserContext.getUserId()));
 *        if (order == null) throw new BizException("订单不存在或不是你的");
 *
 *        // ② 查明细（SQL 已写在 TradeOrderItemMapper.queryByOrderId）
 *        return itemMapper.queryByOrderId(id);
 *
 * 关键设计：为什么先查订单再查明细？
 *   明细表只有 order_id，没有 user_id——如果直接按 order_id 查明细，
 *   攻击者把 id 改成别人的订单号就能读到别人的购买记录。
 *   先确认"这个订单属于当前用户"，再查明细——这就是越权防护。
 *
 * 这个"先校验归属，再操作资源"的模式在整个系统里反复出现：
 *   订单明细、删除订单、支付、发货……任何按 id 操作的接口都要想一遍。
 */
// TODO: 定义 OrderDetailCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.ORDER_DETAIL)
public class OrderDetailCmd extends BaseCmd {
    private TradeOrderMapper orderMapper;
    private TradeOrderItemMapper itemMapper;
    public OrderDetailCmd(TradeOrderMapper orderMapper, TradeOrderItemMapper itemMapper) {
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
    }
    public void validate(Map<String,String>params){
        requireLong(params,"id");
    }
    public Object doCmd(Map<String,String>params) {
        Long id = Long.valueOf(params.get("id"));
        TradeOrder order = orderMapper.selectOne(
                new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getId, id)
                        .eq(TradeOrder::getUserId, UserContext.getUserId())
                        .eq(TradeOrder::getUserType, userType()));
        if (order == null) throw new BizException("订单不存在或不是你的");
        return itemMapper.queryByOrderId(id);
    }
}
