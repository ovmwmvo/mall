package com.mallpro.cmd.tenant;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysTenant;
import com.mallpro.mapper.shared.SysTenantMapper;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * 【平台 admin · 新建租户】
 *
 * tenant_code 是租户编码，只允许小写字母/数字/短横线，且全局唯一。
 * 新建后 status=1（正常），后续用 enable/disable 控制启停，不做物理删除——
 * 租户下已有用户/商品/订单，删掉会留孤儿数据。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.TENANT_CREATE, permission = "system:tenant:create")
public class TenantCreateCmd extends BaseCmd {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,31}$");

    private final SysTenantMapper mapper;

    public TenantCreateCmd(SysTenantMapper mapper) { this.mapper = mapper; }

    @Override
    public void validate(Map<String, String> params) {
        requirePlatformAdmin();
        require(params, "tenantName");
        require(params, "tenantCode");
        String name = params.get("tenantName").trim();
        String code = params.get("tenantCode").trim();
        if (name.length() < 2 || name.length() > 50) {
            throw new BizException("租户名称长度需 2~50");
        }
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw new BizException("租户编码需以小写字母开头，2~32 位小写字母/数字/短横线");
        }
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        String code = params.get("tenantCode").trim();
        // 逻辑删除的行仍占唯一键，必须查"含 deleted"的，不能只查有效的
        if (mapper.findAnyByCode(code) != null) {
            throw new BizException("租户编码已存在：" + code);
        }
        SysTenant tenant = new SysTenant();
        tenant.setTenantName(params.get("tenantName").trim());
        tenant.setTenantCode(code);
        tenant.setStatus(1);
        mapper.insert(tenant);
        return tenant;
    }
}
