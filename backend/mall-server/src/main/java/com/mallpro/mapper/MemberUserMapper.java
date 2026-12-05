package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.MemberUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 【C 端业主 Mapper】
 * 登录要按 (tenant_id, username) 查——同一个手机号在不同小区可以是不同业主。
 */
@Mapper
public interface MemberUserMapper extends BaseMapper<MemberUser> {

    @Select("SELECT * FROM member_user WHERE tenant_id = #{tenantId} " +
            "AND username = #{username} AND deleted = 0 LIMIT 1")
    MemberUser findByUsername(Long tenantId, String username);
}
