package com.mallpro.mapper.system;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.mallpro.entity.SysUser;
import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 【第 2 步 · 用户 Mapper】
 * 任务：定义数据访问接口，查用户、查权限、查角色。
 *   1. @Mapper 注解（MyBatis 扫描标记）+ extends BaseMapper<SysUser>
 *      （继承后白送单表 CRUD，不用写 SQL）。
 *   2. 三个自定义方法，用 @Select 写 SQL（#{参数名} 是 MyBatis 占位符，防 SQL 注入）：
 *   3. 为什么 findByUsername 返回 List 而不是单个？因为多租户下不同租户可能有同名账号，
 *      （uk 是 tenant_id+username），所以查出多条再取第一条。
 * SQL 可以先照着写，重点是理解"用户-角色-菜单"的 RBAC 三表关系。
 */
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

    /**
     * 【权限变更 → token 撤销】某角色下的全部用户 id（用于 RoleAssignMenuCmd / RoleSaveCmd）。
     * 排除 super_admin：超管在 AppController 里有角色直通（roles.contains("super_admin")），
     * 不依赖 sys_role_menu，改菜单/角色不需要踢超管下线（也避免运维改菜单把自己踢出登录）。
     */
    @Select("SELECT DISTINCT ur.user_id FROM sys_user_role ur " +
            "JOIN sys_role r ON r.id = ur.role_id AND r.tenant_id = ur.tenant_id " +
            "WHERE ur.role_id = #{roleId} AND r.role_key <> 'super_admin' AND r.deleted = 0")
    List<Long> queryUserIdsByRole(@Param("roleId") Long roleId);

    /**
     * 【权限变更 → token 撤销】通过某菜单间接持有权限的全部用户 id
     * （用于 MenuSaveCmd 改权限码 / MenuDeleteCmd 删菜单）。
     * 必须在删除 sys_role_menu 关联「之前」调用，否则查不到受影响的人。
     */
    @Select("SELECT DISTINCT ur.user_id FROM sys_user_role ur " +
            "JOIN sys_role r ON r.id = ur.role_id AND r.tenant_id = ur.tenant_id " +
            "JOIN sys_role_menu rm ON rm.role_id = ur.role_id AND rm.tenant_id = ur.tenant_id " +
            "WHERE rm.menu_id = #{menuId} AND r.role_key <> 'super_admin' AND r.deleted = 0")
    List<Long> queryUserIdsByMenu(@Param("menuId") Long menuId);
}
