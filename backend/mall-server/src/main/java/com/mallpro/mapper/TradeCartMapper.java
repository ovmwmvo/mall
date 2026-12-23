package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.TradeCart;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 【第5期 · 购物车 Mapper】完整版
 *
 * 两个自定义方法：
 *   findByUser(userId) —— 查用户购物车，JOIN 商品表带出商品信息（名称/价格/库存）
 *   返回 VO 还是 Map？这里用 Map<String,Object> 简单直接（练习项目），
 *   真实项目应该建 CartVO 类。
 *
 * 唯一键 (tenant_id,user_id,spu_id)，加购时用 selectOne + 判断是否存在来决定 insert 还是累加。
 */
@Mapper
public interface TradeCartMapper extends BaseMapper<TradeCart> {

    @Select("SELECT c.id, c.spu_id AS spuId, c.quantity, " +
            "s.name, s.subtitle, s.price, s.stock, s.status " +
            "FROM trade_cart c JOIN goods_spu s ON c.spu_id = s.id " +
            "WHERE c.user_id = #{userId} AND c.deleted = 0 AND s.deleted = 0 " +
            "ORDER BY c.id DESC")
    List<java.util.Map<String, Object>> findByUser(Long userId);

    /**
     * 查包括逻辑删除在内的购物车行：唯一键 uk_user_spu 不区分 deleted，
     * 下单后旧行被逻辑删除（deleted=1）但仍占着唯一键，直接 insert 会冲突。
     * 加购时要用这个方法找到旧行并"复活"，不能只查 deleted=0 的行。
     */
    @Select("SELECT * FROM trade_cart WHERE tenant_id = #{tenantId} " +
            "AND user_id = #{userId} AND spu_id = #{spuId} LIMIT 1")
    TradeCart findAnyIncludingDeleted(@Param("tenantId") Long tenantId,
                                      @Param("userId") Long userId,
                                      @Param("spuId") Long spuId);

    /** 复活逻辑删除的购物车行：updateById 受逻辑删除拦截，改不了 deleted 字段，必须手写 SQL。 */
    /** 【A01 纵深】WHERE 带 tenant_id + user_id，即使调用方传错 id 也改不到别人的购物车行。 */
    @Update("UPDATE trade_cart SET deleted = 0, quantity = #{quantity}, updated_at = NOW() " +
            "WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}")
    int revive(@Param("id") Long id, @Param("quantity") Integer quantity,
               @Param("tenantId") Long tenantId, @Param("userId") Long userId);
}
