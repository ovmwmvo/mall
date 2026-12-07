package com.mallpro.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mallpro.entity.SeckillActivity;
import com.mallpro.entity.TradeOrder;
import com.mallpro.mapper.SeckillActivityMapper;
import com.mallpro.mapper.TradeOrderMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 【第 12 期 · 对账检测（从 mall-server 搬来，加了运行指标）】
 *
 * 与 mall-server 版本的唯一实质差异：Redis key 前缀不再引用 SeckillService，
 * 改用 SeckillRedisKeys 常量——任务进程不该为了两个字符串把整个在线业务类拉进来。
 *
 * 新增的三个指标只服务于 /job/health：
 *   lastRunAt     上一次跑完的时间（判断"任务是不是还活着"）
 *   lastIssueCount 上一轮的差异条数
 *   runCount      累计轮次
 * 没有这些数字，"任务进程在跑"只能靠翻日志猜。
 *
 * 【拆进程后这个类的位置变了，语义也变了】
 *   mall-server 里它是"顺手跑一下"的旁路；
 *   这里它是本进程的主职责——进程活着就是为了跑它。
 *   所以 @Scheduled 的 initialDelay 保留 60s：给消费者先把积压消息吃掉，
 *   否则第一轮必然把"还没消费到的消息"误判成少卖。
 */
@Slf4j
@Service
public class SeckillReconcileService {

    private final StringRedisTemplate redisTemplate;
    private final SeckillActivityMapper activityMapper;
    private final TradeOrderMapper orderMapper;

    private final AtomicLong runCount = new AtomicLong();
    private final AtomicLong lastRunAt = new AtomicLong();
    private final AtomicLong lastIssueCount = new AtomicLong();

    public SeckillReconcileService(StringRedisTemplate redisTemplate,
                                   SeckillActivityMapper activityMapper,
                                   TradeOrderMapper orderMapper) {
        this.redisTemplate = redisTemplate;
        this.activityMapper = activityMapper;
        this.orderMapper = orderMapper;
    }

    /** 定时对账：默认每 60 秒一次，启动后先等 60 秒，避免和预热/消费抢跑。 */
    @Scheduled(fixedDelayString = "${mall.seckill.reconcile.interval-ms:60000}",
            initialDelayString = "${mall.seckill.reconcile.initial-delay-ms:60000}")
    public void scheduledReconcile() {
        List<ReconcileResult> results = reconcileAll();
        long issues = 0;
        for (ReconcileResult result : results) {
            if (result.hasIssue()) {
                issues++;
                log.warn("秒杀对账发现不一致：{}", result);
            } else {
                log.info("秒杀对账正常：{}", result);
            }
        }
        runCount.incrementAndGet();
        lastRunAt.set(System.currentTimeMillis());
        lastIssueCount.set(issues);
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

        String stockValue = redisTemplate.opsForValue().get(SeckillRedisKeys.STOCK_PREFIX + spuId);
        if (stockValue == null) {
            // 活动未预热，没有可比基线
            return null;
        }
        int stock = parseStock(stockValue);

        Set<String> rawUsers = redisTemplate.opsForSet().members(SeckillRedisKeys.USERS_PREFIX + spuId);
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
        // 多卖：有订单，Redis 幂等集合却没有这个人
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

    public long getRunCount() {
        return runCount.get();
    }

    public long getLastRunAt() {
        return lastRunAt.get();
    }

    public long getLastIssueCount() {
        return lastIssueCount.get();
    }
}
