package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.SeckillActivity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 【第 12 期 · 秒杀活动 Mapper】
 *
 * 对账先要用 BaseMapper.selectList 列出所有启用中的活动，
 * 补单再用 findBySpuId 取回活动配置（价格、租户、总库存）。
 */
@Mapper
public interface SeckillActivityMapper extends BaseMapper<SeckillActivity> {

    @Select("SELECT * FROM seckill_activity WHERE spu_id = #{spuId} AND status = 1 AND deleted = 0")
    SeckillActivity findBySpuId(Long spuId);
}
