package com.mallpro.cmd.order;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【状态机 · 完成】3000 已发货 → 4000 已完成
 *
 * 任务：照 OrderPayCmd 抄，改三个字符串。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.ORDER_FINISH)，extends BaseCmd
 *      构造器注入 TradeOrderMapper。
 *   2. validate：requireLong(params, "id")
 *   3. doCmd：
 *        Long id = Long.valueOf(params.get("id"));
 *        int affected = orderMapper.transition(id, "3000", "4000", UserContext.getUserId());
 *        if (affected == 0) throw new BizException("订单状态不是已发货，或不是你的订单");
 *        return "订单已完成";
 *
 * 这是状态机的终点——4000 之后没有下一步，任何再操作都会 affected=0 被拒。
 */
// TODO: 定义 OrderFinishCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.ORDER_FINISH)
public class OrderFinishCmd extends BaseCmd {
    private TradeOrderMapper orderMapper;
    public OrderFinishCmd(TradeOrderMapper orderMapper) {
        this.orderMapper = orderMapper;
    }
    public void validate(Map<String,String>params){
        requireLong(params,"id");
    }
    public Object doCmd(Map<String,String>params){
        Long id = Long.valueOf(params.get("id"));
        int affected = orderMapper.transition(id,"3000","4000",UserContext.getUserId(),userType());
        if (affected == 0) throw new BizException("订单状态不是已发货，或不是你的订单");
        return "订单已完成";
    }
}
