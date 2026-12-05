-- ============================================================
-- 平台 admin 租户管理：给已初始化的库补菜单与权限数据
-- 执行：mysql -uroot -p mall_pro_learn < backend/src/main/resources/db/migration/tenant-admin.sql
-- 可重复执行（INSERT ... ON DUPLICATE KEY 风格用 NOT EXISTS 守卫）
-- ============================================================

-- 1. 菜单：系统管理下的「租户管理」
INSERT INTO sys_menu (id, tenant_id, parent_id, menu_name, menu_type, path, component, permission, icon, sort)
SELECT 5, 0, 1, '租户管理', 'C', '/system/tenant', 'system/Tenant', 'system:tenant:list', 'office-build', 4
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 5);

-- 2. 超管角色授权（tenant_id=0, role_id=1）
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id)
SELECT 0, 1, 5
WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu WHERE tenant_id = 0 AND role_id = 1 AND menu_id = 5);

-- 3. 核对结果
SELECT id, menu_name, permission FROM sys_menu WHERE id = 5;
SELECT * FROM sys_role_menu WHERE menu_id = 5;
