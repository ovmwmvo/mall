package com.mallpro.cmd.seckill;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.mq.SeckillMqProducer;
import com.mallpro.mq.SeckillOrderMessage;
import com.mallpro.security.UserContext;
import com.mallpro.service.RateLimitService;
import com.mallpro.service.SeckillService;
import com.mallpro.tenant.TenantContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/**
 * 【第6期 D1/D3 · 秒杀抢购】★ 核心命令
 *
 * D1：限流 → Lua 原子预减 → 同步建订单。
 * D3：前面两步不变，第三步改成"投递 MQ 消息"，由消费端异步建订单。
 *
 * 完整链路：
 *   ① 令牌桶限流（最外层，挡掉大部分请求）
 *   ② Lua 原子预减库存 + SADD 幂等（Redis 单线程临界区）
 *   ③ XADD 消息到 Redis Stream，立即返回"排队中"
 *   ④ 消费端异步建订单，靠 seckill_key 唯一索引兜底幂等
 *
 * 【为什么要异步建单】
 *   同步建单时，200 个抢到的请求会同时打 MySQL；改成发消息后，
 *   请求线程只碰 Redis，MySQL 的写入由消费者按自己的节奏处理——削峰。
 *
 * 【发送失败怎么办】
 *   预减已经成功、消息却没发出去 = 少卖（库存扣了没订单）。
 *   这里调 seckillService.compensate() 把库存和用户集合回补，再报错让用户重试。
 *   注意：XADD 超时但实际成功的极端情况会造成多卖，交给 D4 对账修。
 */
// TODO: 定义 SeckillCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SECKILL_DO)
public class SeckillCmd extends BaseCmd {

    private static final BigDecimal SECKILL_PRICE = new BigDecimal("199.00");

    // 压测时需要关闭限流干扰（验证"预减数=订单数"），所以参数化。
    // 默认值保持 10 / 2.0，和 D2 压测一致；启动时可用 --mall.seckill.rate.* 覆盖。
    @Value("${mall.seckill.rate.capacity:10}")
    private int rateCapacity = 10;

    @Value("${mall.seckill.rate.per-second:2.0}")
    private double ratePerSecond = 2.0;

    private final SeckillService seckillService;
    private final RateLimitService rateLimitService;
    private final SeckillMqProducer mqProducer;

    public SeckillCmd(SeckillService seckillService, RateLimitService rateLimitService,
                      SeckillMqProducer mqProducer) {
        this.seckillService = seckillService;
        this.rateLimitService = rateLimitService;
        this.mqProducer = mqProducer;
    }

    @Override
    public void validate(Map<String, String> params) {
        requireLong(params, "spuId");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Long spuId = Long.valueOf(params.get("spuId"));
        Long userId = UserContext.getUserId();

        // 【① 限流】令牌桶：capacity=10, rate=2/秒（压测参数）
        // 放在 Lua 抢购之前——限流不通过的请求连 Redis 库存都不碰
        String rateKey = "rate:seckill:" + spuId;
        Long allowed = rateLimitService.tryAcquire(rateKey, rateCapacity, ratePerSecond);
        if (allowed == null || allowed == 0) throw new BizException("手慢了，请稍后再试");

        // 【② Lua 原子预减】返回 1=抢到 / 0=抢完 / -1=重复抢
        Long result = seckillService.trySeckill(spuId, userId);
        if (result == null || result == 0) throw new BizException("已抢完");
        if (result == -1) throw new BizException("您已参与过秒杀");

        // 【③ 投递消息】订单号提前生成，消费端直接用它，便于全链路追踪
        String seckillKey = spuId + "_" + userId;
        SeckillOrderMessage message = SeckillOrderMessage.of(
                spuId, userId, TenantContext.get(), seckillKey, SECKILL_PRICE, userType());

        RecordId recordId;
        try {
            recordId = mqProducer.send(message);
        } catch (Exception e) {
            // 消息没发出去 → 回补库存和幂等集合，避免少卖
            seckillService.compensate(spuId, userId);
            throw new BizException("系统繁忙，请稍后重试");
        }

        // 【④ 返回】订单是异步创建的，不能再返回 TradeOrder 对象，
        // 而是返回"排队中"+订单号，前端可以拿订单号去查结果。
        Map<String, Object> data = new HashMap<>();
        data.put("status", "QUEUED");
        data.put("orderNo", message.getOrderNo());
        data.put("messageId", recordId == null ? null : recordId.getValue());
        data.put("tip", "抢购成功，订单处理中");
        return data;
    }
}
