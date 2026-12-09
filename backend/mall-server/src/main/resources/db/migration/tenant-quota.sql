-- ============================================================
-- 三端体系 · 租户配额（2026-12-09）
--
-- 背景：三端体系图里承诺"管理所有租户：启停/配额/全局用户"，
--       启停已有、全局用户由 UserListCmd 的 tenant 0 豁免天然实现，
--       只有配额是真缺的。这里补上。
--
-- 配额维度：
--   max_users   后台账号（sys_user）上限 —— 商家端能建多少员工
--   max_members 业主（member_user）上限 —— 小区能住多少业主
--
-- ⚠️ 老租户默认值给 9999（不是 10）：迁移脚本不能把线上租户锁死。
--    新租户由 TenantCreateCmd 显式传值，默认 50/500。
--
-- 生效逻辑（硬拦 + 平台豁免）：
--   UserSaveCmd / MemberRegisterCmd 创建前 COUNT 当前数量，
--   >= 配额则 403；平台 admin（tenant_id=0）不受配额限制。
--
-- 执行：
--   mysql -uroot -p mall_pro_learn < db/migration/tenant-quota.sql
-- ============================================================

ALTER TABLE sys_tenant
  ADD COLUMN max_users INT NOT NULL DEFAULT 9999
      COMMENT '后台账号数上限（sys_user），平台租户0不受限',
  ADD COLUMN max_members INT NOT NULL DEFAULT 9999
      COMMENT '业主数上限（member_user），平台租户0不受限';

-- 索引：配额校验只按 tenant_id 查 sys_tenant 主键即可，不需要额外索引。
-- 但两个计数查询会按 tenant_id 扫表，确认下面两列已有索引：
--   sys_user(tenant_id, deleted)      —— 真分库后该表在 mall_system_learn
--   member_user(tenant_id, deleted)   —— 在 mall_pro_learn
-- 若生产库尚未建，补：
-- ALTER TABLE mall_system_learn.sys_user ADD INDEX idx_tenant_deleted (tenant_id, deleted);
-- ALTER TABLE mall_pro_learn.member_user ADD INDEX idx_tenant_deleted (tenant_id, deleted);
