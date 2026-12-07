package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.TradeOrder;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 【第 12 期 · 订单 Mapper（只搬本进程用到的方法）】
 *
 * 原文件里有 transition / deliverByTenant / updateAddressSnapshot 三个方法，
 * 那些是在线请求用的，留在 mall-server。这里只留两条：
 *   selectBySeckillKeyWithTimeout —— 幂等查
 *   insertWithTimeout             —— 幂等插
 *
 * 为什么要把它们分开而不是整份复制：
 * 进程边界的价值有一半来自"这个进程根本没有执行某类 SQL 的能力"。
 * 如果 job-server 里也躺着 deliver / refund 的 SQL，一旦哪天被误调用，
 * 你很难从代码结构上看出来——边界要靠能力缺失来证明，不是靠自觉。
 *
 * 两条语句都带 @Options(timeout = 3)：跑批最怕的不是报错，是静默卡住。
 * 数据库一慢，没有语句超时的批处理会把线程耗在等锁上，日志还一片安静。
 */
@Mapper
public interface TradeOrderMapper extends BaseMapper<TradeOrder> {

    @Options(timeout = 3)
    @Select("SELECT id, tenant_id, order_no, user_id, total_amount, pay_amount, state, " +
            "pay_time, delivered_time, seckill_key, created_at, updated_at, deleted " +
            "FROM trade_order WHERE seckill_key = #{seckillKey} AND deleted = 0 LIMIT 1")
    TradeOrder selectBySeckillKeyWithTimeout(@Param("seckillKey") String seckillKey);

    @Options(timeout = 3, useGeneratedKeys = true, keyProperty = "id")
    @Insert("INSERT INTO trade_order (tenant_id, order_no, user_id, user_type, total_amount, pay_amount, state, seckill_key) " +
            "VALUES (#{tenantId}, #{orderNo}, #{userId}, #{userType}, #{totalAmount}, #{payAmount}, #{state}, #{seckillKey})")
    int insertWithTimeout(TradeOrder order);
}
