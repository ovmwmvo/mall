package com.mallpro.cmd.tenant;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysTenant;
import com.mallpro.mapper.SysTenantMapper;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【平台 admin · 停用租户】status 1→0。
 *
 * 保护机制：不允许停用 tenant_id=0（运营平台本身）和 id=1（示例商户，可选保护）——
 * 这里只硬保护 0，示例商户也允许停用（压测后可能就要停）。
 * 停用后该租户用户登录仍可登录，但业务侧可据此拒绝操作（本期只做状态标记）。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.TENANT_DISABLE, permission = "system:tenant:disable")
public class TenantDisableCmd extends BaseCmd {

    private final SysTenantMapper mapper;

    public TenantDisableCmd(SysTenantMapper mapper) { this.mapper = mapper; }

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
        return mapper.selectById(id);
    }
}
