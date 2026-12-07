package com.mallpro.cmd.system;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.PageResult;
import com.mallpro.common.PageResultUtil;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.tenant.TenantContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C1 · 用户分页列表】
 *
 * 任务：按分页参数查用户列表，返回 {records, total, ...}。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_LIST, permission = "system:user:list")
 *      extends BaseCmd。构造器注入 SysUserMapper。
 *   2. validate：requireLogin()（列表也要求登录）。
 *   3. doCmd 步骤：
 *        a) 读分页参数：pageNum = Long.parseLong(params.getOrDefault("pageNum", "1"))
 *                       pageSize = Long.parseLong(params.getOrDefault("pageSize", "10"))
 *        b) 造条件构造器：LambdaQueryWrapper<SysUser> w = new LambdaQueryWrapper<>();
 *        c) 多租户隔离：非运营平台才拼 tenant_id 条件——
 *             if (!TenantContext.isPlatform()) w.eq(SysUser::getTenantId, TenantContext.get());
 *           运营平台 tenantId=0 能看全部；商户只看自己的。
 *        d) 可选按用户名模糊查：if (params.get("username") 非空) w.like(SysUser::getUsername, ...)
 *        e) w.orderByDesc(SysUser::getId)
 *        f) Page<SysUser> page = userMapper.selectPage(new Page<>(pageNum, pageSize), w);
 *        g) return PageResultUtil.of(page);
 *
 * 关键点：LambdaQueryWrapper 用方法引用 SysUser::getTenantId 而不是字符串 "tenant_id"——
 * 编译期就能查错，改字段名 IDE 会跟着改，这是 MyBatis-Plus 比手写 SQL 安全的地方。
 */
// TODO: 定义 UserListCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_LIST,permission = "system:user:list")
public class UserListCmd extends BaseCmd {
    private final SysUserMapper userMapper;

    public UserListCmd(SysUserMapper userMapper) { this.userMapper = userMapper; }

    @Override
    public void validate(Map<String,String> params){
        requireLogin();
    }

    @Override
    public Object doCmd(Map<String, String> params) {
        long pageNum = Long.parseLong(params.getOrDefault("pageNum","1"));
        long pageSize = Long.parseLong(params.getOrDefault("pageSize","10"));

        LambdaQueryWrapper<SysUser> w = new LambdaQueryWrapper<>();
        if(!TenantContext.isPlatform()) w.eq(SysUser::getTenantId, TenantContext.get());
        if(params.get("username")!=null && !params.get("username").isEmpty()) w.like(SysUser::getUsername,params.get("username"));
        w.orderByAsc(SysUser::getId);
        Page<SysUser> page = userMapper.selectPage(new Page<>(pageNum,pageSize),w);
        return PageResultUtil.of(page);
    }

}
