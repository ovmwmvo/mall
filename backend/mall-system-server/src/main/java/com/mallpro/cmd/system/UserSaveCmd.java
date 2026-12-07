package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.entity.SysUser;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.tenant.TenantContext;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 【C1 · 用户新增/编辑】
 *
 * 任务：一个命令同时处理新增（id 为空）和编辑（id 非空）。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_SAVE, permission = "system:user:list")
 *      extends BaseCmd。构造器注入 SysUserMapper；BCryptPasswordEncoder 直接 new。
 *   2. validate：require(params, "username")；新增时还要 require(params, "password")。
 *   3. doCmd：
 *        String id = params.get("id");
 *        SysUser user = new SysUser();
 *        user.setUsername(...); user.setNickname(...); user.setPhone(...);
 *        user.setEmail(...); user.setStatus(Integer.valueOf(params.getOrDefault("status","1")));
 *
 *        if (id == null || id.isBlank()) {            // 新增
 *          user.setTenantId(TenantContext.get());     // 归属当前租户
 *          user.setPassword(encoder.encode(params.get("password")));  // BCrypt 加密！
 *          userMapper.insert(user);
 *        } else {                                      // 编辑
 *          user.setId(Long.valueOf(id));
 *          userMapper.updateById(user);               // password 为 null → 不更新该列
 *        }
 *        return user;
 *
 * 关键点：
 *   - 新增密码必须 BCrypt 加密（encoder.encode），绝不能明文存；
 *   - 编辑时 user 的 password 是 null，MyBatis-Plus 默认忽略 null 字段，所以不会把密码清掉——
 *     这正是“新增/编辑用一个方法”能成立的原因。
 */
// TODO: 定义 UserSaveCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_SAVE,permission = "system:user:list")
public class UserSaveCmd extends BaseCmd {

    private SysUserMapper userMapper;
    private BCryptPasswordEncoder encoder =  new BCryptPasswordEncoder();

    public UserSaveCmd(SysUserMapper userMapper){this.userMapper = userMapper;}
    @Override
    public void validate(Map<String, String> params) {
        require(params,"username");
        //require(params,"password");
    }
    public Object doCmd(Map<String,String> params){
        String id = params.get("id");
        SysUser user = new SysUser();
        user.setUsername(params.get("username"));user.setNickname(params.get("nickname"));user.setPhone(params.get("phone"));
        user.setEmail(params.get("email"));user.setStatus(Integer.valueOf(params.getOrDefault("status","1")));

        if (id==null||id.isBlank()){
            user.setTenantId(TenantContext.get());
            user.setPassword(encoder.encode(params.get("password")));
            userMapper.insert(user);
            Long roleId = userMapper.queryRoleIdBykey(TenantContext.get(),"normal_user");
            if (roleId!=null)userMapper.insertUserRole(TenantContext.get(),user.getId(),roleId);
        }else{
            user.setId(Long.valueOf(id));
            userMapper.updateById(user);
        }
        return user;
    }
}
