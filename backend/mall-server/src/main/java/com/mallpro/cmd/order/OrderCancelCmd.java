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
 * 【状态机 · 取消】1000 待支付 → 5000 已取消
 * 注意：真实项目里取消订单还要**退还库存**（把扣掉的库存加回去）——
 * 练习项目先不做，但你要知道这个业务闭环：下单扣库存，取消要还库存。
 * 这也是第6期秒杀要处理的关键问题之一。
 */

@Component
@MiniCmd(serviceCode = ServiceCodes.ORDER_CANCEL)
public class OrderCancelCmd extends BaseCmd{

    private TradeOrderMapper orderMapper;
    public OrderCancelCmd(TradeOrderMapper orderMapper) {
        this.orderMapper = orderMapper;
    }
    public void validate(Map<String,String>params){
        requireLong(params,"id");
    }
    public Object doCmd(Map<String,String>params){
        Long id = Long.valueOf(params.get("id"));
        Long userId = UserContext.getUserId();
        int affected = orderMapper.transition(id,"1000","5000",userId,userType());
        if (affected == 0) {
            if (orderMapper.selectOwned(id, userId, userType()) == null) {
                throw new BizException(404, "订单不存在或不是你的");
            }
            // 消息保持原样（前端和测试都依赖这句文案），只把错误码从 500 改成 409
            throw new BizException(409, "只有待支付订单能取消");
        }
        return "订单已取消";
    }

}
