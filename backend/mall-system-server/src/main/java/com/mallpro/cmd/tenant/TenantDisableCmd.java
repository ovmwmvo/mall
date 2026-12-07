package com.mallpro.cmd.tenant;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysTenant;
import com.mallpro.mapper.shared.SysTenantMapper;
import com.mallpro.service.TenantAccessGuard;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【平台 admin · 停用租户】status 1→0。
 *
 * 保护机制：不允许停用 tenant_id=0（运营平台本身）和 id=1（示例商户，可选保护）——
 * 这里只硬保护 0，示例商户也允许停用（压测后可能就要停）。
 * 停用后该租户下所有账号（后台 sys_user + C 端 member_user）立即无法登录，
 * 已签发的旧 token 也在 JwtAuthFilter 入口被拦——闸门统一在 TenantAccessGuard。
 * 平台自身 id=0 硬保护，不受影响。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.TENANT_DISABLE, permission = "system:tenant:disable")
public class TenantDisableCmd extends BaseCmd {

    private final SysTenantMapper mapper;
    private final TenantAccessGuard tenantGuard;

    public TenantDisableCmd(SysTenantMapper mapper, TenantAccessGuard tenantGuard) {
        this.mapper = mapper;
        this.tenantGuard = tenantGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        requirePlatformAdmin();
        long id = requireLong(params, "id");
        if (id == 0L) {
            throw new BizException("不能停用运营平台自身");
        }
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long id = Long.parseLong(params.get("id"));
        SysTenant tenant = mapper.selectById(id);
        if (tenant == null) {
            throw new BizException("租户不存在");
        }
        if (tenant.getStatus() != null && tenant.getStatus() == 0) {
            return tenant;                    // 已停用，幂等返回
        }
        tenant.setStatus(0);
        mapper.updateById(tenant);
        tenantGuard.invalidate(id);            // 请求闸门有 5s 缓存，停用要即时生效
        return mapper.selectById(id);
    }
}
