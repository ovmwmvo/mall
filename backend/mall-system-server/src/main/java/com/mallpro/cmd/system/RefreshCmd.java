package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.security.JwtUtil;
import com.mallpro.service.TenantAccessGuard;
import com.mallpro.service.TokenGuardService;
import com.mallpro.service.UserStateGuard;
import io.jsonwebtoken.Claims;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 【后台端刷新令牌 · auth.refresh】（双 token 轮换）
 *
 * 为什么 allowAnonymous：
 *   调用它的时候 access 往往已经过期（401），带不了有效 Authorization，
 *   身份凭证是参数里的 refreshToken。真正的校验在 doCmd 里：
 *     1) 验签 + 未过期（parse 抛异常即 401）
 *     2) typ 必须是 refresh（access token 拿来这里也不认）
 *     3) Redis `jwt:refresh:{jti}` 必须存在且归属该 userId（登出/禁用/改权限/已被用过 → 401）
 *     4) 账号当前状态、租户状态复核（与过滤器同一套 guard）
 *     5) 一次性消费旧 refresh（GETDEL）→ 签新 access + 新 refresh（轮换，旧 refresh 复用即 401）
 *   权限重新查库：即使改了角色/菜单没触发撤销，续出来的新 access 也是最新权限。
 *
 * 返回结构与 auth.login 对齐（token / refreshToken / userId / tenantId / nickname / permissions / roles），
 * 前端拦截器换完 token 后会重放原请求，业务代码无感。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.AUTH_REFRESH, allowAnonymous = true)
public class RefreshCmd extends BaseCmd {

    private final JwtUtil jwtUtil;
    private final TokenGuardService tokenGuard;
    private final SysUserMapper userMapper;
    private final UserStateGuard userStateGuard;
    private final TenantAccessGuard tenantGuard;

    public RefreshCmd(JwtUtil jwtUtil, TokenGuardService tokenGuard, SysUserMapper userMapper,
                      UserStateGuard userStateGuard, TenantAccessGuard tenantGuard) {
        this.jwtUtil = jwtUtil;
        this.tokenGuard = tokenGuard;
        this.userMapper = userMapper;
        this.userStateGuard = userStateGuard;
        this.tenantGuard = tenantGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        require(params, "refreshToken");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        Claims claims;
        try {
            claims = jwtUtil.parse(params.get("refreshToken"));
        } catch (Exception e) {
            throw new BizException(401, "刷新令牌无效或已过期，请重新登录");
        }
        if (!"refresh".equals(claims.get("typ"))) {
            throw new BizException(401, "刷新令牌无效，请重新登录");
        }
        Object userTypeClaim = claims.get("userType");
        if (userTypeClaim != null && "member".equals(userTypeClaim.toString())) {
            // 业主令牌只能走 member.refresh（业务进程），不能在这里换后台 access
            throw new BizException(401, "刷新令牌无效，请重新登录");
        }
        Long userId;
        Long tenantId;
        try {
            userId = ((Number) claims.get("userId")).longValue();
            tenantId = ((Number) claims.get("tenantId")).longValue();
        } catch (Exception e) {
            throw new BizException(401, "刷新令牌无效，请重新登录");
        }
        String username = claims.getSubject();
        String jti = claims.getId();

        // 先只读校验，再做状态复核，最后才一次性消费（避免状态不对时白白把令牌消费掉）
        if (!tokenGuard.isRefreshActive(jti, "admin", userId)) {
            throw new BizException(401, "登录已失效，请重新登录");
        }
        if (!userStateGuard.isActive(userId)) {
            throw new BizException(401, "账号已停用，请联系管理员");
        }
        if (!tenantGuard.isActive(tenantId)) {
            throw new BizException(403, "租户已停用，请联系平台管理员");
        }
        // 一次性消费（GETDEL）：并发双刷只有一个请求能成功
        if (!tokenGuard.consumeRefresh(jti, "admin", userId)) {
            throw new BizException(401, "登录已失效，请重新登录");
        }

        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(401, "登录已失效，请重新登录");
        }
        List<String> permissions = userMapper.queryPermissions(userId);
        List<String> roles = userMapper.queryRoles(userId);

        String token = jwtUtil.generate(userId, tenantId, username, permissions, roles);
        String refreshToken = jwtUtil.generateRefresh(userId, tenantId, username, null);
        tokenGuard.storeRefresh(jwtUtil.parse(refreshToken).getId(), "admin",
                userId, jwtUtil.getRefreshExpirationMs() / 1000);

        Map<String, Object> result = new HashMap<>();
        result.put("token", token);
        result.put("refreshToken", refreshToken);
        result.put("expiresIn", jwtUtil.getExpirationMs() / 1000);
        result.put("userId", userId);
        result.put("tenantId", tenantId);
        result.put("nickname", user.getNickname());
        result.put("permissions", permissions);
        result.put("roles", roles);
        return result;
    }
}
