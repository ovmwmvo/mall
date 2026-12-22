-- ============================================================
-- 默认口令标记列（2026-12-22）
-- 目的：把"是否仍是默认口令"从启动时逐个 BCrypt 比对，改成写入时记标记，
--       启动自检只需 SELECT COUNT(*) WHERE weak_password=1（毫秒级）。
--
-- 执行：mysql -uroot -p < backend/mall-server/src/main/resources/db/migration/weak-password-flag.sql
-- 幂等：用 information_schema 判断列是否存在，重复执行安全。
-- 两库：sys_user 在 mall_system_learn；member_user 在 mall_pro_learn。
-- ============================================================

-- 种子哈希：db/data.sql 里 admin/shopadmin 用的是同一个固定 BCrypt(123456)
-- 回填时按这个哈希精确匹配，避免把用户自己改成 123456 的账号误标（那种情况极少，
-- 且登录时会被重新判定并写回标记）。

SET @seed_hash = '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi';

-- ---- 1. sys_user（mall_system_learn）----
SET @db = 'mall_system_learn';
SET @tbl = 'sys_user';
SET @has_col = (SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = @db AND TABLE_NAME = @tbl AND COLUMN_NAME = 'weak_password');
SET @sql = IF(@has_col = 0,
    'ALTER TABLE mall_system_learn.sys_user ADD COLUMN weak_password TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''1=仍是默认口令，登录/改密时维护''',
    'SELECT ''sys_user.weak_password 已存在，跳过''');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

UPDATE mall_system_learn.sys_user SET weak_password = 1
WHERE deleted = 0 AND password = @seed_hash;

-- ---- 2. member_user（mall_pro_learn）----
SET @tbl = 'member_user';
SET @has_col = (SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = 'mall_pro_learn' AND TABLE_NAME = @tbl AND COLUMN_NAME = 'weak_password');
SET @sql = IF(@has_col = 0,
    'ALTER TABLE mall_pro_learn.member_user ADD COLUMN weak_password TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''1=仍是默认口令，登录/改密时维护''',
    'SELECT ''member_user.weak_password 已存在，跳过''');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

UPDATE mall_pro_learn.member_user SET weak_password = 1
WHERE deleted = 0 AND password = @seed_hash;

-- ---- 验证 ----
SELECT 'sys_user' AS tbl, COUNT(*) AS weak_count FROM mall_system_learn.sys_user WHERE deleted=0 AND weak_password=1
UNION ALL
SELECT 'member_user', COUNT(*) FROM mall_pro_learn.member_user WHERE deleted=0 AND weak_password=1;
