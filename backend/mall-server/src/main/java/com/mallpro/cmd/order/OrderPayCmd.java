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
 * 【状态机 · 支付】1000 待支付 → 2000 已支付
 *
 * 任务：调用 TradeOrderMapper.transition() 做条件更新，影响行数 0 就是非法跳转。
 * 为什么用条件更新而不是"先查再改"：
 *   先 SELECT 看 state=1000 再 UPDATE，两次点击支付可能都查到 1000，造成重复支付。
 *   条件更新把"检查+修改"合成一条 SQL，数据库层面原子——只有一个请求能成功。
 * transition 方法内部还用 CASE WHEN 在 toState=2000 时自动设 pay_time=NOW()，
 * 不用我们手动 set——这是把状态相关的副作用收拢到 Mapper 里。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.ORDER_PAY)
public class OrderPayCmd extends BaseCmd{
    private TradeOrderMapper orderMapper;
    public OrderPayCmd(TradeOrderMapper orderMapper) {
        this.orderMapper = orderMapper;
    }
    public void validate(Map<String,String>params){
        requireLong(params,"id");
    }
    public Object doCmd(Map<String,String>params){
        Long id = Long.valueOf(params.get("id"));
        Long userId = UserContext.getUserId();
        int affected = orderMapper.transition(id,"1000","2000",userId,userType());
        if (affected == 0) {
            // 【越权错误码】原来一律 500，把客户端问题报成「系统异常」。
            // 现在分两种：不是你的/不存在 → 404（不泄露存在性）；状态不对 → 409。
            if (orderMapper.selectOwned(id, userId, userType()) == null) {
                throw new BizException(404, "订单不存在或不是你的");
            }
            throw new BizException(409, "订单状态不是待支付，无法支付");
        }
        return "支付成功";
    }

}
