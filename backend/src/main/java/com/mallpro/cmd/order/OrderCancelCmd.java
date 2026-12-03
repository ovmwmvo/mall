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
 *
 * 任务：照 OrderPayCmd 抄，改三个字符串。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.ORDER_CANCEL)，extends BaseCmd
 *      构造器注入 TradeOrderMapper。
 *   2. validate：requireLong(params, "id")
 *   3. doCmd：
 *        Long id = Long.valueOf(params.get("id"));
 *        int affected = orderMapper.transition(id, "1000", "5000", UserContext.getUserId());
 *        if (affected == 0) throw new BizException("只有待支付订单能取消");
 *        return "订单已取消";
 *
 * 注意：真实项目里取消订单还要**退还库存**（把扣掉的库存加回去）——
 * 练习项目先不做，但你要知道这个业务闭环：下单扣库存，取消要还库存。
 * 这也是第6期秒杀要处理的关键问题之一。
 */
// TODO: 定义 OrderCancelCmd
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
        int affected = orderMapper.transition(id,"1000","5000",UserContext.getUserId(),userType());
        if (affected == 0) throw new BizException("只有待支付订单能取消");
        return "订单已取消";
    }

}
