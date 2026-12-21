package com.mallpro.service;

import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import org.springframework.stereotype.Component;

/**
 * 【后台用户状态复核】system-server 域
 *
 * 对标 macrozheng/mall 的 JwtAuthenticationTokenFilter：
 * 过滤器每次请求都 loadUserByUsername 查最新状态，禁用立刻生效。
 * 本项目 JWT 里只有签发时的快照，不查库的话「禁用后旧 token 24h 内仍可用」。
 *
 * 这里按主键查 sys_user（selectById 自动带 deleted=0，逻辑删除的用户查不到 → 视为不可用）。
 * 不缓存：主键查询开销极低，换来「禁用 / 删除立即生效」，不给安全留窗口。
 * 注意：只覆盖本进程能访问的 mall_system_learn.sys_user；业务进程（mall-server）
 * 里的 admin token 由它通过 internal 调用回查这里，见 SystemUserStateClient。
 */
@Component
public class UserStateGuard {

    private final SysUserMapper mapper;

    public UserStateGuard(SysUserMapper mapper) {
        this.mapper = mapper;
    }

    /** 用户是否可用：存在、status=1、未逻辑删除。 */
    public boolean isActive(Long userId) {
        if (userId == null) return false;
        SysUser user = mapper.selectById(userId);
        return user != null && user.getStatus() != null && user.getStatus() == 1;
    }
}
