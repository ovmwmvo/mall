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
 *
 * 任务：和 UserListCmd 几乎一样——分页 + 多租户隔离 + 可选模糊搜索。
 *
 * 提示（照 UserListCmd 抄，把 SysUser 换成 SysRole）：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.SYSTEM_ROLE_LIST, permission = "system:role:list")
 *      extends BaseCmd，构造器注入 SysRoleMapper。
 *   2. validate：requireLogin()
 *   3. doCmd：
 *        pageNum/pageSize 用 getOrDefault("pageNum","1") / ("pageSize","10")
 *        LambdaQueryWrapper<SysRole> w = new LambdaQueryWrapper<>();
 *        if (!TenantContext.isPlatform()) w.eq(SysRole::getTenantId, TenantContext.get());
 *        if (params.get("roleName") 非空) w.like(SysRole::getRoleName, ...)
 *        w.orderByAsc(SysRole::getId)
 *        Page<SysRole> page = roleMapper.selectPage(new Page<>(pageNum,pageSize), w);
 *        return PageResultUtil.of(page);
 *
 * 这是"模式复用"——第 4 期你写了用户列表，角色列表就是同一个套路，
 * 真正复杂的只有下面的分配菜单权限。
 */
// TODO: 定义 RoleListCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_ROLE_LIST, permission = "system:role:list")
public class RoleListCmd extends BaseCmd{
    private final SysRoleMapper roleMapper;
    public RoleListCmd(SysRoleMapper roleMapper) {this.roleMapper=roleMapper;}
    @Override
    public void validate(Map<String,String>params) {requireLogin();}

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
