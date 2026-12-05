package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.TradeOrderItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 【第5期 · 订单明细 Mapper】完整版
 *
 * 继承 BaseMapper，下单时批量 insert 明细。
 */
@Mapper
public interface TradeOrderItemMapper extends BaseMapper<TradeOrderItem> {

    /**
     * 【订单明细 · 查某订单的商品清单】完整版
     *
     * 按 order_id 查明细，按 id 排序（保持下单时的顺序）。
     * 注意：这里只按 order_id 过滤，归属校验在 OrderDetailCmd 里做
     * （先确认订单是当前用户的，再查明细）——分层职责要清楚。
     */
    @Select("SELECT * FROM trade_order_item WHERE order_id = #{orderId} " +
            "AND deleted = 0 ORDER BY id ASC")
    List<TradeOrderItem> queryByOrderId(Long orderId);
}
