package com.mallpro.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.entity.SeckillActivity;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.SeckillActivityMapper;
import com.mallpro.mapper.TradeOrderMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 【第6期 D4 · 对账检测】
 *
 * 每个活动周期性地核对三方数据：
 *   Redis 库存 seckill:stock:{spuId}
 *   Redis 幂等集合 seckill:users:{spuId}
 *   MySQL 订单 trade_order（按 seckill_key = spuId_userId 匹配）
 *
 * 使用的核心不变量：
 *   ① stock + 已抢人数 == totalStock
 *      每预减一次扣 1 库存、加 1 个用户；每补偿一次还 1 库存、删 1 个用户。
 *      两边同时变，和应该恒定。不等说明预热/补偿/手工改数据出了问题。
 *   ② 已抢人数 == 订单数
 *      少卖 = Redis 说抢到了但没订单；多卖 = 有订单但 Redis 没记录。
 *   ③ 订单数 <= totalStock
 *      超卖是严重问题，单独标红。
 *
 * 本任务只负责"发现问题、输出清单"，不做修复——修复在下一块（补偿）实现。
 */
@Slf4j
@Service
public class SeckillReconcileService {

    private final StringRedisTemplate redisTemplate;
    private final SeckillActivityMapper activityMapper;
    private final TradeOrderMapper orderMapper;

    /** 第 12 期开关：默认 true（单进程跑法不变），四进程部署时由启动脚本置 false。 */
    @Value("${mall.job.local-scheduling:true}")
    private boolean localSchedulingEnabled = true;

    public SeckillReconcileService(StringRedisTemplate redisTemplate,
                                   SeckillActivityMapper activityMapper,
                                   TradeOrderMapper orderMapper) {
        this.redisTemplate = redisTemplate;
        this.activityMapper = activityMapper;
        this.orderMapper = orderMapper;
    }

    /**
     * 定时对账：默认每 60 秒一次，启动后先等 60 秒，避免和预热抢跑。
     *
     * 【第 12 期】定时触发已归 mall-job-server。这里保留方法（手动命令
     * seckill.reconcile 还要用它），但默认只在单进程跑法下自动执行；
     * 四进程部署时启动脚本传 --mall.job.local-scheduling=false 把它关掉。
     *
     * 为什么不整块删掉：定时任务是"触发器"，对账逻辑是"能力"。
     * 触发器可以搬家，能力要留在原服务里响应手动命令——否则运维想看一次
     * 对账结果就得跑去任务进程，而任务进程没有命令入口。
     */
    @Scheduled(fixedDelayString = "${mall.seckill.reconcile.interval-ms:60000}",
            initialDelayString = "${mall.seckill.reconcile.initial-delay-ms:60000}")
    public void scheduledReconcile() {
        if (!localSchedulingEnabled) {
            return;
        }
        for (ReconcileResult result : reconcileAll()) {
            if (result.hasIssue()) {
                log.warn("秒杀对账发现不一致：{}", result);
            } else {
                log.info("秒杀对账正常：{}", result);
            }
        }
    }

    public List<ReconcileResult> reconcileAll() {
        List<SeckillActivity> activities = activityMapper.selectList(
                new LambdaQueryWrapper<SeckillActivity>().eq(SeckillActivity::getStatus, 1));
        List<ReconcileResult> results = new ArrayList<>();
        for (SeckillActivity activity : activities) {
            ReconcileResult result = reconcileOne(activity.getSpuId());
            if (result != null) {
                results.add(result);
            }
        }
        return results;
    }

    /**
     * 对单个商品做一次对账。返回 null 表示该活动还没预热（没有库存 key），
     * 不算异常，跳过即可。
     */
    public ReconcileResult reconcileOne(Long spuId) {
        SeckillActivity activity = activityMapper.findBySpuId(spuId);
        if (activity == null) {
            return null;
        }

        String stockValue = redisTemplate.opsForValue().get(SeckillService.STOCK_KEY_PREFIX + spuId);
        if (stockValue == null) {
            // 活动未预热，没有可比基线
            return null;
        }
        int stock = parseStock(stockValue);

        Set<String> rawUsers = redisTemplate.opsForSet().members(SeckillService.USERS_KEY_PREFIX + spuId);
        Set<Long> userIds = new LinkedHashSet<>();
        if (rawUsers != null) {
            for (String raw : rawUsers) {
                try {
                    userIds.add(Long.valueOf(raw));
                } catch (NumberFormatException e) {
                    log.warn("幂等集合中存在非法 userId：{}", raw);
                }
            }
        }

        // 订单里所有带 seckill_key 的记录，在 Java 侧按当前 spuId 过滤
        // （不用 LIKE '1_%'，因为 SQL 里 '_' 是通配符，容易写出隐蔽 bug）
        List<TradeOrder> orders = orderMapper.selectList(
                new LambdaQueryWrapper<TradeOrder>().isNotNull(TradeOrder::getSeckillKey));
        String prefix = spuId + "_";
        Set<Long> orderUserIds = new HashSet<>();
        int orderCount = 0;
        for (TradeOrder order : orders) {
            String key = order.getSeckillKey();
            if (key == null || !key.startsWith(prefix)) {
                continue;
            }
            orderCount++;
            try {
                orderUserIds.add(Long.valueOf(key.substring(prefix.length())));
            } catch (NumberFormatException e) {
                log.warn("订单幂等键格式非法：{}", key);
            }
        }

        // 少卖：Redis 记了抢到，却没有订单
        List<Long> missing = new ArrayList<>(userIds);
        missing.removeAll(orderUserIds);
        // 多卖：有订单，Redis 幂等集合却没有这个人（XADD 超时补偿后仍建单等场景）
        List<Long> extra = new ArrayList<>(orderUserIds);
        extra.removeAll(userIds);

        int totalStock = activity.getTotalStock() == null ? 0 : activity.getTotalStock();
        ReconcileResult result = new ReconcileResult();
        result.setSpuId(spuId);
        result.setTotalStock(totalStock);
        result.setStock(stock);
        result.setUserCount(userIds.size());
        result.setOrderCount(orderCount);
        result.setMissingUserIds(missing);
        result.setExtraUserIds(extra);
        result.setStockGap(stock + userIds.size() - totalStock);
        result.setOverSold(orderCount > totalStock);
        return result;
    }

    private int parseStock(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            log.warn("Redis 库存值非法：{}", value);
            return 0;
        }
    }
}
