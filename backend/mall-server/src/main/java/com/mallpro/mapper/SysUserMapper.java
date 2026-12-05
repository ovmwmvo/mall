package com.mallpro.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.SysUser;
import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 【第 2 步 · 用户 Mapper】
 *
 * 任务：定义数据访问接口，查用户、查权限、查角色。
 *
 * 提示：
 *   1. @Mapper 注解（MyBatis 扫描标记）+ extends BaseMapper<SysUser>
 *      （继承后白送单表 CRUD，不用写 SQL）。
 *   2. 三个自定义方法，用 @Select 写 SQL（#{参数名} 是 MyBatis 占位符，防 SQL 注入）：
 *
 *      findByUsername(String username) 返回 List<SysUser>：
 *        SELECT u.* FROM sys_user u
 *        JOIN sys_user_role ur ON u.id = ur.user_id AND u.tenant_id = ur.tenant_id
 *        JOIN sys_role r ON ur.role_id = r.id AND ur.tenant_id = r.tenant_id
 *        WHERE u.username = #{username} AND u.deleted = 0 AND r.status = 1
 *
 *      queryPermissions(Long userId) 返回 List<String>（查 sys_menu.permission）：
 *        三表 JOIN：sys_menu m → sys_role_menu rm → sys_user_role ur
 *        WHERE ur.user_id = #{userId} AND m.permission IS NOT NULL AND m.deleted = 0
 *
 *      queryRoles(Long userId) 返回 List<String>（查 sys_role.role_key）：
 *        两表 JOIN：sys_role r → sys_user_role ur
 *        WHERE ur.user_id = #{userId} AND r.deleted = 0
 *
 *   3. 为什么 findByUsername 返回 List 而不是单个？因为多租户下不同租户可能有同名账号，
 *      （uk 是 tenant_id+username），所以查出多条再取第一条。
 *
 * SQL 可以先照着写，重点是理解"用户-角色-菜单"的 RBAC 三表关系。
 */
// TODO: 定义 SysUserMapper
@Mapper
public interface SysUserMapper extends BaseMapper<SysUser>{

    @Select("SELECT u.* FROM sys_user u "+
            "JOIN sys_user_role ur ON u.id = ur.user_id AND u.tenant_id = ur.tenant_id "+
            "JOIN sys_role r ON ur.role_id = r.id AND ur.tenant_id = r.tenant_id "+
            "WHERE u.username = #{username} AND u.deleted = 0 AND r.status = 1")
    List<SysUser> findByUsername(String username);


    @Select("SELECT DISTINCT m.permission FROM sys_menu m "+
            "JOIN sys_role_menu rm ON m.id = rm.menu_id "+
            "JOIN sys_user_role ur ON rm.role_id = ur.role_id AND rm.tenant_id = ur.tenant_id "+
            "WHERE ur.user_id = #{userId} AND m.permission IS NOT NULL AND m.deleted = 0")
    List<String> queryPermissions(Long userId);


    @Select("SELECT DISTINCT r.role_key FROM sys_role r "+
            "JOIN sys_user_role ur ON r.id = ur.role_id AND r.tenant_id = ur.tenant_id "+
            "WHERE ur.user_id = #{userId} AND r.deleted = 0")
    List<String> queryRoles(Long userId);

    @Insert("INSERT INTO sys_user_role(tenant_id, user_id, role_id) " +
            "VALUES(#{tenantId}, #{userId}, #{roleId})")
    int insertUserRole(Long tenantId, Long userId, Long roleId);

    @Select("SELECT id FROM sys_role WHERE tenant_id = #{tenantId}" +
            " AND role_key = #{roleKey} AND deleted = 0")
    Long queryRoleIdBykey(Long tenantId, String roleKey);
}
