package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.MemberAddress;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 【C 端 · 收货地址 Mapper】
 *
 * 自定义方法只有一个：clearDefault —— 把某业主除指定 id 外的默认地址全部清掉。
 * 为什么要手写 SQL：updateById 一次只能改一行，"清默认"是批量 UPDATE。
 *
 * 归属校验（userId 过滤）全部放在命令层做，Mapper 保持朴素。
 */
@Mapper
public interface MemberAddressMapper extends BaseMapper<MemberAddress> {

    /**
     * 查某业主的全部地址，默认地址排最前，其余按创建时间倒序。
     * 逻辑删除由 MyBatis-Plus 拦截（BaseMapper 的 selectList 自动拼 deleted=0）。
     */
    @Select("SELECT * FROM member_address WHERE user_id = #{userId} AND deleted = 0 " +
            "ORDER BY is_default DESC, id DESC")
    java.util.List<MemberAddress> listByUser(@Param("userId") Long userId);

    /**
     * 清默认地址：把该业主除 excludeId 以外的 is_default=1 全部置 0。
     * setDefault 命令里"先清后设"的第一步。
     */
    @Update("UPDATE member_address SET is_default = 0, updated_at = NOW() " +
            "WHERE user_id = #{userId} AND is_default = 1 AND id != #{excludeId} AND deleted = 0")
    int clearDefault(@Param("userId") Long userId, @Param("excludeId") Long excludeId);
}
