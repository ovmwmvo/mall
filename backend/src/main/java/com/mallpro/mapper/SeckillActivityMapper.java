package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.SeckillActivity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 【第6期 · 秒杀活动 Mapper】完整版
 *
 * 继承 BaseMapper 白送 CRUD，一个自定义方法按商品 id 查活动。
 */
@Mapper
public interface SeckillActivityMapper extends BaseMapper<SeckillActivity> {

    @Select("SELECT * FROM seckill_activity WHERE spu_id = #{spuId} AND status = 1 AND deleted = 0")
    SeckillActivity findBySpuId(Long spuId);
}
