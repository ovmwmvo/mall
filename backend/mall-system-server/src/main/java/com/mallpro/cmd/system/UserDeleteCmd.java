package com.mallpro.cmd.system;

import com.mallpro.cmd.BaseCmd;
import com.mallpro.cmd.MiniCmd;
import com.mallpro.common.ServiceCodes;
import com.mallpro.common.BizException;
import com.mallpro.mapper.system.SysUserMapper;
import com.mallpro.security.UserContext;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 【C1 · 删除用户】
 *
 * 任务：按 id 删除用户。
 *
 * 提示：
 *   1. @Component + @MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_DELETE, permission = "system:user:list")
 *      extends BaseCmd。构造器注入 SysUserMapper。
 *   2. validate：requireLong(params, "id")（BaseCmd 的工具方法，顺便校验是不是数字）。
 *   3. doCmd：
 *        userMapper.deleteById(Long.parseLong(params.get("id")));
 *        return "删除成功";
 *
 * 关键点：yml 里配了逻辑删除（logic-delete-field: deleted），
 * 所以 deleteById 实际执行的是 UPDATE sys_user SET deleted=1 WHERE id=?，数据还在表里。
 * 这就是为什么删除后列表里看不到了，但数据库里记录没少。
 */
// TODO: 定义 UserDeleteCmd
@Component
@MiniCmd(serviceCode = ServiceCodes.SYSTEM_USER_DELETE,permission = "system:user:list")
public class UserDeleteCmd extends BaseCmd {
    private SysUserMapper userMapper;
    public UserDeleteCmd(SysUserMapper userMapper) {this.userMapper = userMapper;}
    @Override
    public void validate(Map<String, String> params) {
        requireLong(params,"id");
    }

    @Override
    public Object doCmd(Map<String, String> params) {
       Long id = Long.parseLong(params.get("id"));

       if (id.equals(UserContext.getUserId())){
           throw new BizException(403,"不能删除当前用户");
       }

       List<String> roles = userMapper.queryRoles(id);
       if (roles != null && roles.contains("super_admin")){
           throw new BizException(403,"不能删除超级管理员");
       }
       userMapper.deleteById(id);
       return "删除成功";
    }
}
