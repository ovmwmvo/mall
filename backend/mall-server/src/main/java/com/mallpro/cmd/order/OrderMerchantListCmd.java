package com.mallpro.cmd.order;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.PageResultUtil;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【商家订单列表 · 补齐三端缺口】
 *
 * 背景：order:list 按 user_id + user_type 过滤（"我的订单"），业主下的单归属业主的 user_id，
 * 商家账号（shopadmin）调它只会看到 0 条；而 order:deliver 按 tenant_id 过滤，
 * 两条命令口径不一致 → 商家明明能发货，却看不到该发哪些单。
 *
 * 本命令与 order:deliver 对齐，按 tenant_id 查本商户全部订单（含业主单），
 * 让后台订单页的"本店订单"视图能列出并操作这些单。
 *
 * 隔离要点：
 *  1. tenant_id 从 UserContext 取（token 里来），绝不接受前端传参——防改 tenant_id 越权；
 *  2. 业主 token 走不进来：AppController 的 MEMBER_ALLOWED 白名单不含本命令（自动 403），
 *    这里再加一道防御纵深（requireMember 的反向闸门）；
 *  3. permission 复用 order:list——shopadmin 与 super_admin 的 JWT 都已带此码，免改角色数据。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.ORDER_MERCHANT_LIST, permission = "order:list")
public class OrderMerchantListCmd extends BaseCmd {
    private final TradeOrderMapper orderMapper;

    public OrderMerchantListCmd(TradeOrderMapper orderMapper) {
        this.orderMapper = orderMapper;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLogin();
        // 反向闸门：即使将来有人误把本命令加进 MEMBER_ALLOWED，业主也进不来。
        if (isMember()) {
            throw new BizException(403, "请使用后台账号操作");
        }
        // 【P2 参数校验】分页参数走注解：pageSize 1~100。
        checkBean(params, com.mallpro.validation.req.PageReq.class);
    }

    public Object doCmd(Map<String, String> params) {
        Long tenantId = UserContext.get().getTenantId();
        if (tenantId == null) {
            throw new BizException(401, "缺少租户上下文");
        }

        long pageNum = Long.parseLong(params.getOrDefault("pageNum", "1"));
        long pageSize = Long.parseLong(params.getOrDefault("pageSize", "10"));

        LambdaQueryWrapper<TradeOrder> w = new LambdaQueryWrapper<>();
        // 只按租户过滤：不限制 user_id / user_type —— 本商户的业主单和后台单都要列出。
        w.eq(TradeOrder::getTenantId, tenantId);
        w.eq(TradeOrder::getDeleted, 0);
        w.orderByDesc(TradeOrder::getId);
        return PageResultUtil.of(orderMapper.selectPage(new Page<>(pageNum, pageSize), w));
    }
}
