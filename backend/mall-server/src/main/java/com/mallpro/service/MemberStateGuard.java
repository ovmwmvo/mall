package com.mallpro.service;

import com.mallpro.entity.MemberUser;
import com.mallpro.mapper.MemberUserMapper;
import org.springframework.stereotype.Component;

/**
 * 【C 端业主状态复核】
 *
 * 过滤器每请求按主键查 member_user 最新状态（selectById 自动带 deleted=0）。
 * 不缓存：主键查询开销低，换「禁用立即生效」。
 */
@Component
public class MemberStateGuard {

    private final MemberUserMapper mapper;

    public MemberStateGuard(MemberUserMapper mapper) {
        this.mapper = mapper;
    }

    public boolean isActive(Long userId) {
        if (userId == null) return false;
        MemberUser user = mapper.selectById(userId);
        return user != null && user.getStatus() != null && user.getStatus() == 1;
    }
}
