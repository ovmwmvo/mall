package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.BizException;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysTenant;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.shared.SysTenantMapper;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.tenant.TenantContext;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C1 · 用户新增/编辑】
 * 任务：一个命令同时处理新增（id 为空）和编辑（id 非空）。
 * 关键点：
 *   - 新增密码必须 BCrypt 加密（encoder.encode），绝不能明文存；
 *   - 编辑时 user 的 password 是 null，MyBatis-Plus 默认忽略 null 字段，所以不会把密码清掉——
 *     这正是“新增/编辑用一个方法”能成立的原因。
 */

@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_SAVE,permission = "system:user:list")
public class UserSaveCmd extends BaseCmd {
    private SysUserMapper userMapper;
    private SysTenantMapper tenantMapper;   // 共享表 sys_tenant 在业务库，走 shared 数据源
    private com.mallpro.service.TokenGuardService tokenGuard;
    private BCryptPasswordEncoder encoder =  new BCryptPasswordEncoder();
    public UserSaveCmd(SysUserMapper userMapper, SysTenantMapper tenantMapper,
                       com.mallpro.service.TokenGuardService tokenGuard){
        this.userMapper = userMapper;
        this.tenantMapper = tenantMapper;
        this.tokenGuard = tokenGuard;
    }
    @Override
    public void validate(Map<String, String> params) {
        require(params,"username");
        //新增时还要 require(params, "password")
    }
    public Object doCmd(Map<String,String> params){
        String id = params.get("id");
        SysUser user = new SysUser();
        user.setUsername(params.get("username"));user.setNickname(params.get("nickname"));user.setPhone(params.get("phone"));
        user.setEmail(params.get("email"));user.setStatus(Integer.valueOf(params.getOrDefault("status","1")));

        if (id==null||id.isBlank()){                // 新增
            Long tenantId = TenantContext.get();
            // 【三端体系 · 配额硬拦】平台 tenant 0 是超管，不受配额限制。
            // sys_tenant 是共享表（在业务库），查询走 shared 数据源的 tenantMapper。
            if (tenantId != null && tenantId != 0L) {
                SysTenant tenant = tenantMapper.selectById(tenantId);
                Integer quota = tenant == null ? null : tenant.getMaxUsers();
                if (quota != null && quota > 0) {
                    long used = userMapper.selectCount(
                            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<SysUser>()
                                    .eq(SysUser::getTenantId, tenantId));
                    if (used >= quota) {
                        throw new BizException("后台账号配额已满（上限 " + quota + "），请联系平台管理员");
                    }
                }
            }
            user.setTenantId(tenantId); // 归属当前租户
            user.setPassword(encoder.encode(params.get("password")));// BCrypt 加密！
            userMapper.insert(user);
            Long roleId = userMapper.queryRoleIdBykey(TenantContext.get(),"normal_user");
            if (roleId!=null)userMapper.insertUserRole(TenantContext.get(),user.getId(),roleId);
        }else{                                      // 编辑
            // 【A01 归属覆盖】按 id 查目标并校验租户归属，挡住跨租户改用户（如禁用平台超管）
            Long targetId = Long.valueOf(id);
            SysUser existing = userMapper.selectById(targetId);
            if (existing == null) throw new BizException(404, "用户不存在");
            requireSameTenant(existing.getTenantId(), "用户不存在");
            user.setId(targetId);
            userMapper.updateById(user);// password 为 null → 不更新该列
            // 【token 撤销】禁用（status != 1）→ 撤销该用户此前签发的全部 token：
            // 后台域靠过滤器每请求查库兜底，业务域（mall-server）靠这个 Redis 时间点拦截。
            if (user.getStatus() != null && user.getStatus() != 1) {
                tokenGuard.revokeAll("admin", user.getId());
            }
        }
        return user;
    }
}
