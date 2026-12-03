package com.mallpro.cmd.order;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.MemberAddress;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.MemberAddressMapper;
import com.mallpro.mapper.TradeOrderMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C 端 · 修改已下单订单的收货地址】
 *
 * 业务规则：只有"未发货"（state 1000 待支付 / 2000 已支付）才能改；
 * 发货后（3000）快递单都打出来了，改地址没有意义——想改走售后。
 * 下单时没挂地址的订单（秒杀单、老流程单）也可以在这里补挂。
 *
 * M1 检查表落点：
 *   [1] validate：id / addressId 必须是数字，且必须是业主身份
 *   [2] 对象级归属：订单按 id+userId+userType 查，地址按 id+userId 查，
 *       两个都不是"传了就用"——查不到统一 404，不泄露存在性
 *   [5] 状态机：state IN ('1000','2000') 写在 UPDATE 的 WHERE 里（乐观锁），
 *       先查后改双保险：查的时候给出人话报错，改的时候防并发竞态
 *       （商家恰好在改的瞬间发货，UPDATE 影响行数 0，如实报"已发货不能改"）
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.ORDER_UPDATE_ADDRESS)
public class OrderUpdateAddressCmd extends BaseCmd {

    private final TradeOrderMapper orderMapper;
    private final MemberAddressMapper addressMapper;

    public OrderUpdateAddressCmd(TradeOrderMapper orderMapper, MemberAddressMapper addressMapper) {
        this.orderMapper = orderMapper;
        this.addressMapper = addressMapper;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireMember();                 // 改收货地址是买家行为，后台 token 不行
        requireLong(params, "id");       // 订单 id
        requireLong(params, "addressId");// 新地址 id（必传，不存在"清空地址"）
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long orderId = Long.parseLong(params.get("id"));
        long addressId = Long.parseLong(params.get("addressId"));
        long userId = UserContext.getUserId();

        // ① 新地址归属校验：必须是当前业主自己的地址
        MemberAddress address = addressMapper.selectOne(
                new LambdaQueryWrapper<MemberAddress>()
                        .eq(MemberAddress::getId, addressId)
                        .eq(MemberAddress::getUserId, userId));
        if (address == null) {
            throw new BizException(404, "收货地址不存在");
        }

        // ② 订单归属 + 状态前置检查：这一步是为了给出准确的人话报错
        TradeOrder order = orderMapper.selectOne(
                new LambdaQueryWrapper<TradeOrder>()
                        .eq(TradeOrder::getId, orderId)
                        .eq(TradeOrder::getUserId, userId)
                        .eq(TradeOrder::getUserType, userType()));
        if (order == null) {
            throw new BizException(404, "订单不存在或不是你的");
        }
        if (!"1000".equals(order.getState()) && !"2000".equals(order.getState())) {
            throw new BizException(rejectMessage(order.getState()));
        }

        // ③ 条件更新落快照：WHERE 里再带一次 state，防"检查到更新之间"商家发货的竞态
        String addressDetail = address.getProvince() + address.getCity()
                + address.getDistrict() + address.getDetail();
        int affected = orderMapper.updateAddressSnapshot(orderId, userId, userType(),
                addressId, address.getReceiver(), address.getPhone(), addressDetail);
        if (affected == 0) {
            // 走到这里说明"检查到更新之间"状态变了（并发发货/取消），
            // 不能再笼统说"已发货"——如实说明是状态变化。
            throw new BizException("订单状态已变化，不能修改收货地址（可能刚发货或取消）");
        }

        return orderMapper.selectById(orderId);
    }

    /**
     * 按实际状态给准确报错：以前统一说"已发货"，
     * 订单已取消时这句是错的（HTTP 冒烟里发现的文案 bug）。
     */
    private String rejectMessage(String state) {
        if ("5000".equals(state)) return "订单已取消，不能修改收货地址";
        if ("3000".equals(state) || "4000".equals(state)) return "订单已发货/已完成，不能修改收货地址";
        return "订单当前状态不允许修改收货地址（仅待支付/已支付可改）";
    }
}
