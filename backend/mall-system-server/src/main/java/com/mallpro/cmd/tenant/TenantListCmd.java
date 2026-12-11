package com.mallpro.cmd.tenant;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.PageResult;
import com.mallpro.common.PageResultUtil;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysTenant;
import com.mallpro.mapper.shared.SysTenantMapper;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【平台 admin · 租户列表】
 * sys_tenant 表本身没有 tenant_id（它是租户的定义），所以不需要按租户过滤，
 * 平台超管看全部。支持按名称模糊查、按状态筛。
 */
@Component
@MiniCmd(serviceCode = ServiceCodes.TENANT_LIST, permission = "system:tenant:list")
public class TenantListCmd extends BaseCmd {

    private final SysTenantMapper mapper;

    public TenantListCmd(SysTenantMapper mapper) { this.mapper = mapper; }

    @Override
    public void validate(Map<String, String> params) {
        requirePlatformAdmin();
        // 【P2 参数校验】分页参数走注解：pageSize 1~100。
        checkBean(params, com.mallpro.validation.req.PageReq.class);
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long pageNum = Long.parseLong(params.getOrDefault("pageNum", "1"));
        long pageSize = Long.parseLong(params.getOrDefault("pageSize", "10"));

        LambdaQueryWrapper<SysTenant> w = new LambdaQueryWrapper<>();
        String name = params.get("tenantName");
        if (name != null && !name.isBlank()) {
            w.like(SysTenant::getTenantName, name);
        }
        String status = params.get("status");
        if (status != null && !status.isBlank()) {
            w.eq(SysTenant::getStatus, Integer.parseInt(status));
        }
        w.orderByAsc(SysTenant::getId);
        return PageResultUtil.of(mapper.selectPage(new Page<>(pageNum, pageSize), w));
    }
}
