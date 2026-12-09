package com.mallpro.mapper.system;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.SysRole;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 【C2 · 角色 Mapper】
 * 角色表的数据访问，继承 BaseMapper 白送 CRUD。
 * 自定义方法（查用户的角色列表，给用户管理页回显用）：
 *   List<SysRole> findByUserId(Long userId);
 *@Mapper + extends BaseMapper<SysRole>，import org.apache.ibatis.annotations.Select。
 * 这段 SQL 和 SysUserMapper.queryRoles() 是姊妹——那边查 role_key 字符串，
 * 这边查完整角色对象（要 id 做分配菜单用）。
 */
public interface SysRoleMapper extends BaseMapper<SysRole> {
    @Select("SELECT r.* FROM sys_role r " +
            "JOIN sys_user_role ur ON r.id = ur.role_id AND r.tenant_id = ur.tenant_id " +
            "WHERE ur.user_id = #{userId} AND r.deleted = 0")
    List<SysRole> queryRolesByUserId(Long userId);
}
