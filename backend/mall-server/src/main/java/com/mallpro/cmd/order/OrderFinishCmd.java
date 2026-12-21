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
 * 这是状态机的终点——4000 之后没有下一步，任何再操作都会 affected=0 被拒。
 */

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
        Long userId = UserContext.getUserId();
        int affected = orderMapper.transition(id,"3000","4000",userId,userType());
        if (affected == 0) {
            if (orderMapper.selectOwned(id, userId, userType()) == null) {
                throw new BizException(404, "订单不存在或不是你的");
            }
            throw new BizException(409, "订单状态不是已发货，无法完成");
        }
        return "订单已完成";
    }
}
