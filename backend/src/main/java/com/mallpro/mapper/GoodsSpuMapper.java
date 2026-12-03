package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.GoodsSpu;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

/**
 * 【第5期 · 商品 Mapper】完整版
 *
 * 一个关键的原子扣库存方法——下单防超卖的核心：
 *
 *   UPDATE goods_spu SET stock = stock - #{num}
 *   WHERE id = #{spuId} AND stock >= #{num}
 *
 * 为什么带 `stock >= #{num}` 条件：这是"条件更新"，数据库层面保证原子性。
 * 两个请求同时扣最后 1 件，只有一个能成功（另一个 WHERE 不满足，影响行数为 0）。
 * 如果先 SELECT 查库存再 UPDATE，会有"检查完到更新之间被别人改了"的竞态——超卖。
 *
 * 返回 int（影响行数）：0 表示库存不足，下单要回滚。
 */
@Mapper
public interface GoodsSpuMapper extends BaseMapper<GoodsSpu> {

    @Update("UPDATE goods_spu SET stock = stock - #{num} " +
            "WHERE id = #{spuId} AND stock >= #{num} AND deleted = 0")
    int deductStock(Long spuId, Integer num);
}
