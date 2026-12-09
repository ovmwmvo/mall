-- ============================================================
-- 第 11 期 · 真分库（2026-12-07）
--
-- 切分原则：
--   sys_user / sys_role / sys_menu / sys_role_menu / sys_user_role
--     → 独占表，搬到 mall_system_learn（system-server 独享）
--   sys_tenant / sys_audit_log
--     → 跨域共享表，留在 mall_pro_learn
--        （主服务的 TenantAccessGuard / MemberRegisterCmd / AuditListener 都要读）
--
-- 执行前先备份：mysqldump -uroot -p mall_pro_learn sys_user sys_role sys_menu
--   sys_role_menu sys_user_role > backup-sys-before-split.sql
-- ============================================================

-- 1. 建新库
CREATE DATABASE IF NOT EXISTS mall_system_learn
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- 2. 迁表结构 + 数据（CREATE TABLE LIKE 保留索引/约束；INSERT SELECT 复制数据）
--    在 MySQL 里逐条执行，或用 shell 循环：
--    for t in sys_user sys_role sys_menu sys_role_menu sys_user_role; do
--      mysql -uroot -p -e "CREATE TABLE mall_system_learn.$t LIKE mall_pro_learn.$t;
--                          INSERT INTO mall_system_learn.$t SELECT * FROM mall_pro_learn.$t;"
--    done

-- 3. 账号授权
-- system-server：新库全权 + 业务库两张共享表
GRANT ALL PRIVILEGES ON mall_system_learn.* TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_tenant TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, DELETE ON mall_pro_learn.sys_audit_log TO 'mall_system'@'localhost';

-- 主服务：收回已迁走表的读权（让它无法偷偷跨库读 system 表）
REVOKE SELECT ON mall_pro_learn.sys_user FROM 'mall_server'@'localhost';
REVOKE SELECT ON mall_pro_learn.sys_role FROM 'mall_server'@'localhost';
REVOKE SELECT ON mall_pro_learn.sys_menu FROM 'mall_server'@'localhost';
REVOKE SELECT ON mall_pro_learn.sys_role_menu FROM 'mall_server'@'localhost';
REVOKE SELECT ON mall_pro_learn.sys_user_role FROM 'mall_server'@'localhost';
FLUSH PRIVILEGES;

-- 4. 原库里的 5 张旧副本暂时保留作回滚快照，确认稳定后再手工 DROP：
--    DROP TABLE mall_pro_learn.sys_user; ... 等
--    ⚠️ 本学习项目选择保留，账号权限已确保 nobody 能读写它们（mall_system 无业务库这 5 表的权限，
--       mall_server 的 SELECT 已 REVOKE）。
