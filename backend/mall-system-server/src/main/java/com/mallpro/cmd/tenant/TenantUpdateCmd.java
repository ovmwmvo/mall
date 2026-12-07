package com.mallpro.cmd.tenant;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysTenant;
import com.mallpro.mapper.shared.SysTenantMapper;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【平台 admin · 编辑租户】只改名称，编码是身份标识不给改。
 * id 必须是有效租户；名称长度校验与新建一致。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.TENANT_UPDATE, permission = "system:tenant:update")
public class TenantUpdateCmd extends BaseCmd {

    private final SysTenantMapper mapper;

    public TenantUpdateCmd(SysTenantMapper mapper) { this.mapper = mapper; }

    @Override
    public void validate(Map<String, String> params) {
        requirePlatformAdmin();
        requireLong(params, "id");
        require(params, "tenantName");
        String name = params.get("tenantName").trim();
        if (name.length() < 2 || name.length() > 50) {
            throw new BizException("租户名称长度需 2~50");
        }
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long id = Long.parseLong(params.get("id"));
        SysTenant tenant = mapper.selectById(id);
        if (tenant == null) {
            throw new BizException("租户不存在");
        }
        tenant.setTenantName(params.get("tenantName").trim());
        mapper.updateById(tenant);
        return mapper.selectById(id);
    }
}
