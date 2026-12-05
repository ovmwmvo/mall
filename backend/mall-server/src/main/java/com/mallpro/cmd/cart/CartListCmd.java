package com.mallpro.cmd.cart;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.mapper.TradeCartMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 【第5期 · 查看购物车】
 *
 * 任务：返回当前用户的购物车，带商品名称/价格/库存。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.CART_LIST)，extends BaseCmd
 *      构造器注入 TradeCartMapper。
 *   2. validate：requireLogin()
 *   3. doCmd：
 *        return cartMapper.findByUser(UserContext.getUserId());
 *
 * SQL 已经写在 TradeCartMapper.findByUser() 里了（JOIN 商品表带出信息），
 * 这个命令薄到只有一行——这就是为什么前面的分层有意义。
 */
// TODO: 定义 CartListCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.CART_LIST)
public class CartListCmd extends BaseCmd {
    private  TradeCartMapper cartMapper;
    public CartListCmd(TradeCartMapper tradeCartMapper) {this.cartMapper = tradeCartMapper;}
    @Override
    public void validate(Map<String,String>params){
        requireLogin();
    }

    public Object doCmd(Map<String,String>params){
        return cartMapper.findByUser(UserContext.getUserId());
    }

}
