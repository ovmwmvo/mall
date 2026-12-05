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
 * 【状态机 · 发货】2000 已支付 → 3000 已发货
 *
 * 任务：照 OrderPayCmd 抄，改三个字符串。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.ORDER_DELIVER)，extends BaseCmd
 *      构造器注入 TradeOrderMapper。
 *   2. validate：requireLong(params, "id")
 *   3. doCmd：
 *        Long id = Long.valueOf(params.get("id"));
 *        int affected = orderMapper.transition(id, "2000", "3000", UserContext.getUserId());
 *        if (affected == 0) throw new BizException("订单状态不是已支付，或不是你的订单");
 *        return "发货成功";
 *
 * transition 会在 toState=3000 时自动设 delivered_time=NOW()。
 *
 * 思考题（先不动手）：真实电商里"发货"是商家操作，买家不该有这个权限。
 * 现在用 UserContext.getUserId() 限制"只能操作自己的订单"——意味着买家也能发货。
 * 练习项目先这样；真实项目这里要加管理员角色判断。
 */
// TODO: 定义 OrderDeliverCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.ORDER_DELIVER)
public class OrderDeliverCmd extends BaseCmd{
    private TradeOrderMapper orderMapper;
    public OrderDeliverCmd(TradeOrderMapper orderMapper) {
        this.orderMapper = orderMapper;
    }
    public void validate(Map<String,String>params){
        requireLong(params,"id");
    }
    public Object doCmd(Map<String,String>params){
        Long id = Long.valueOf(params.get("id"));
        // 发货是商家操作买家订单：按 tenant 隔离，不能按 user_id
        // （按 user_id 会变成"买家只能发自己的单"，语义完全反了）
        Long tenantId = UserContext.get().getTenantId();
        if (tenantId == null) throw new BizException(401, "缺少租户上下文");
        int affected = orderMapper.deliverByTenant(id, tenantId);
        if (affected == 0) throw new BizException("订单状态不是已支付，或不属于本商户");
        return "发货成功";
    }

}
