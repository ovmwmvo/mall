package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.SysTenant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 【平台 admin · 租户 Mapper】
 * 继承 BaseMapper 白送 CRUD。额外一个按编码查（含逻辑删除行）用于校验唯一性——
 * 唯一键 tenant_code 不管 deleted 都会占着，不能只查 deleted=0。
 */
@Mapper
public interface SysTenantMapper extends BaseMapper<SysTenant> {

    @Select("SELECT * FROM sys_tenant WHERE tenant_code = #{code} LIMIT 1")
    SysTenant findAnyByCode(String code);
}
