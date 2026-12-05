-- ============================================================
-- 第 10 期：审计日志标记来源进程（网关转发 vs 本地执行）
--
-- 执行：mysql -uroot -p mall_pro_learn < audit-source.sql
-- 可重复执行：information_schema 守卫
--
-- 背景：拆成两个进程后，一个 system:* 请求会在审计表留下两条记录：
--   ① 主服务网关记一条 "proxy"（转发动作）
--   ② system-server 记一条 "local"（真正执行）
-- 这不是重复，是完整调用链；加 source 字段让 audit:list 能区分和过滤。
-- ============================================================

SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = 'mall_pro_learn'
    AND TABLE_NAME = 'sys_audit_log'
    AND COLUMN_NAME = 'source'
);

SET @sql = IF(@col_exists = 0,
  'ALTER TABLE sys_audit_log ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT ''local'' COMMENT ''审计来源: local=本地执行 proxy=网关转发'' AFTER service_code',
  'SELECT ''source column already exists'' AS msg'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 历史数据全部标记为 local（拆分前都是单进程本地执行）
UPDATE sys_audit_log SET source = 'local' WHERE source IS NULL OR source = '';

SELECT source, COUNT(*) AS cnt FROM sys_audit_log GROUP BY source;
