-- ============================================================
-- 审计日志查询：给已初始化的库补菜单与授权
-- 可重复执行（NOT EXISTS 守卫）
-- 注意：sys_audit_log 表在 schema.sql 里本来就有，无需建表
-- ============================================================

INSERT INTO sys_menu (id, tenant_id, parent_id, menu_name, menu_type, path, component, permission, icon, sort)
SELECT 6, 0, 1, '审计日志', 'C', '/system/audit', 'system/Audit', 'system:audit:list', 'documentation', 5
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE id = 6);

INSERT INTO sys_role_menu (tenant_id, role_id, menu_id)
SELECT 0, 1, 6
WHERE NOT EXISTS (SELECT 1 FROM sys_role_menu WHERE tenant_id = 0 AND role_id = 1 AND menu_id = 6);

-- 清理历史明文密码：源头已在 AppController.maskParams 堵住，这里清掉旧数据
UPDATE sys_audit_log SET params = 'password=******'
WHERE params LIKE '%password=%' AND params NOT LIKE '%password=******%';

SELECT id, menu_name, permission FROM sys_menu WHERE id = 6;
SELECT COUNT(*) AS remaining_plaintext FROM sys_audit_log WHERE params LIKE '%password=secret%';
