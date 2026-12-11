package com.mallpro.cmd.system;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.PageResult;
import com.mallpro.common.PageResultUtil;
import com.mallpro.entity.SysRole;
import com.mallpro.mapper.system.SysRoleMapper;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C2 · 角色分页列表】
 * 和 UserListCmd 几乎一样——分页 + 多租户隔离 + 可选模糊搜索。
 * 这是"模式复用"——第 4 期你写了用户列表，角色列表就是同一个套路，
 * 真正复杂的只有下面的分配菜单权限。
 */

@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_ROLE_LIST, permission = "system:role:list")
public class RoleListCmd extends BaseCmd{
    private final SysRoleMapper roleMapper;
    public RoleListCmd(SysRoleMapper roleMapper) {this.roleMapper=roleMapper;}
    @Override
    public void validate(Map<String,String>params) {
        requireLogin();
        // 【P2 参数校验】分页参数走注解：pageSize 1~100。
        checkBean(params, com.mallpro.validation.req.PageReq.class);
    }

    public Object doCmd(Map<String,String>params) {
        long pageNum = Long.parseLong(params.getOrDefault("pageNum","1"));
        long pageSize = Long.parseLong(params.getOrDefault("pageSize","10"));
        LambdaQueryWrapper<SysRole> w = new LambdaQueryWrapper<>();
        if(!TenantContext.isPlatform())w.eq(SysRole::getTenantId,TenantContext.get());
        if (params.get("roleName")!=null && !params.get("roleName").equals(""))
            w.like(SysRole::getRoleName,params.get("roleName"));
        w.orderByAsc(SysRole::getId);
        Page<SysRole> page = roleMapper.selectPage(new Page<>(pageNum,pageSize),w);
        return PageResultUtil.of(page);
    }
}
