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
        // 配额可选：不传就保持原值（与 Create 不同，Update 不能默默重置）
        for (String key : new String[]{"maxUsers", "maxMembers"}) {
            String raw = params.get(key);
            if (raw == null || raw.isBlank()) continue;
            int v;
            try { v = Integer.parseInt(raw.trim()); }
            catch (NumberFormatException e) { throw new BizException(key + " 必须是整数"); }
            if (v < 1 || v > 99999) throw new BizException(key + " 需在 1~99999 之间");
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
        // 不传则保持原值；允许调低到低于当前用量——只拦新增，不追溯删除已有账号。
        // 这样运维可以先调配额再清理超编账号，不用反过来。
        if (params.get("maxUsers") != null && !params.get("maxUsers").isBlank()) {
            tenant.setMaxUsers(Integer.parseInt(params.get("maxUsers").trim()));
        }
        if (params.get("maxMembers") != null && !params.get("maxMembers").isBlank()) {
            tenant.setMaxMembers(Integer.parseInt(params.get("maxMembers").trim()));
        }
        mapper.updateById(tenant);
        return mapper.selectById(id);
    }
}
