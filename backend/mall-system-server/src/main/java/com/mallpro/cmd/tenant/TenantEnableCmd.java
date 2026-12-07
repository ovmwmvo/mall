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
 * 【平台 admin · 启用租户】status 0→1。
 * 用条件更新（WHERE id AND status=0），天然幂等：重复启用不报错。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.TENANT_ENABLE, permission = "system:tenant:enable")
public class TenantEnableCmd extends BaseCmd {

    private final SysTenantMapper mapper;
    private final TenantAccessGuard tenantGuard;

    public TenantEnableCmd(SysTenantMapper mapper, TenantAccessGuard tenantGuard) {
        this.mapper = mapper;
        this.tenantGuard = tenantGuard;
    }

    @Override
    public void validate(Map<String, String> params) {
        requirePlatformAdmin();
        requireLong(params, "id");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long id = Long.parseLong(params.get("id"));
        SysTenant tenant = mapper.selectById(id);
        if (tenant == null) {
            throw new BizException("租户不存在");
        }
        if (tenant.getStatus() != null && tenant.getStatus() == 1) {
            return tenant;                    // 已启用，幂等返回
        }
        tenant.setStatus(1);
        mapper.updateById(tenant);
        tenantGuard.invalidate(id);            // 启用同样要清掉"停用"缓存
        return mapper.selectById(id);
    }
}
