package com.mallpro.service;

/**
 * 【第 12 期 · 秒杀相关 Redis key 前缀】
 *
 * 原先是 SeckillService 里的两个 public 常量。拆进程后不能再去 import SeckillService——
 * 那个类里带着 Lua 脚本、活动预热、抢购下单，全是"在线请求"的东西，
 * 为了两个字符串把它整个拉进任务进程，等于把业务代码又带回来了。
 *
 * 拆成独立的常量类，比"复制粘贴两个字符串到对账服务里"更好的地方是：
 * 对账、补偿、消费者三处引用同一个常量，将来改前缀只改一行。
 * 代价是多一个文件——但契约类本来就该小到只有一行内容。
 */
public final class SeckillRedisKeys {

    /** Redis 秒杀库存：seckill:stock:{spuId} */
    public static final String STOCK_PREFIX = "seckill:stock:";

    /** Redis 已抢用户集合：seckill:users:{spuId} */
    public static final String USERS_PREFIX = "seckill:users:";

    private SeckillRedisKeys() {
    }
}
