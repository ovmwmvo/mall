package com.mallpro.service;

import com.mallpro.common.BizException;
import com.mallpro.entity.SysTenant;
import com.mallpro.mapper.shared.SysTenantMapper;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 【租户启停闸门】
 *
 * 停用租户（tenant:disable）过去只改 sys_tenant.status，登录链完全不看这个字段，
 * 停用后业主/商户管理员照样登录下单。这里把闸门收口到一处，三个入口共用：
 *   1) MemberLoginCmd  —— C 端业主登录
 *   2) LoginCmd        —— 后台账号登录
 *   3) JwtAuthFilter   —— 已签发的旧 token（JWT 无状态，不拦就一直有效到过期）
 *
 * 平台自身 tenant_id=0 豁免：sys_tenant 里 platform 行的 status=0 是
 * 「它不是商户、不参与启停」的语义，且 TenantDisableCmd 硬禁止停用 id=0，
 * 所以平台超管永远不受影响。
 *
 * 查询缓存只用于请求闸门（5 秒）：秒杀压测每请求少打一次 DB；
 * 登录闸门不缓存，停用/启用必须立刻生效。生产环境应换成 Redis 并支持主动失效。
 */
@Component
public class TenantAccessGuard {

    public static final long PLATFORM_TENANT_ID = 0L;
    private static final long CACHE_TTL_MS = 5000L;

    private final SysTenantMapper mapper;
    private final ConcurrentHashMap<Long, CacheEntry> cache = new ConcurrentHashMap<>();

    public TenantAccessGuard(SysTenantMapper mapper) {
        this.mapper = mapper;
    }

    /** 登录实时校验，停用即拒，不读缓存。 */
    public void assertLoginAllowed(long tenantId) {
        if (tenantId == PLATFORM_TENANT_ID) {
            return;
        }
        SysTenant tenant = mapper.selectById(tenantId);
        if (tenant == null) {
            throw new BizException("租户不存在");
        }
        if (tenant.getStatus() == null || tenant.getStatus() != 1) {
            throw new BizException("租户已停用，请联系平台管理员");
        }
    }

    /** 请求闸门用：带 5 秒缓存，避免每个请求都查库。 */
    public boolean isActive(long tenantId) {
        if (tenantId == PLATFORM_TENANT_ID) {
            return true;
        }
        long now = System.currentTimeMillis();
        CacheEntry entry = cache.get(tenantId);
        if (entry != null && entry.expireAt > now) {
            return entry.active;
        }
        SysTenant tenant = mapper.selectById(tenantId);
        boolean active = tenant != null && tenant.getStatus() != null && tenant.getStatus() == 1;
        cache.put(tenantId, new CacheEntry(active, now + CACHE_TTL_MS));
        return active;
    }

    /** 测试用：停用/启用后立刻清缓存，避免等 5 秒。 */
    public void invalidate(long tenantId) {
        cache.remove(tenantId);
    }

    private static class CacheEntry {
        final boolean active;
        final long expireAt;
        CacheEntry(boolean active, long expireAt) {
            this.active = active;
            this.expireAt = expireAt;
        }
    }
}
