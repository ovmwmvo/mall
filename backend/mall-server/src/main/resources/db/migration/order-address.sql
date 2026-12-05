-- ============================================================
-- 下单挂收货地址：给已初始化的库补 trade_order 的 4 个列
-- 可重复执行（information_schema 守卫 + 动态 SQL）
-- 新库跑 schema.sql 的不需要执行本文件
-- ============================================================

SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'trade_order'
    AND COLUMN_NAME = 'address_detail');

SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE trade_order
     ADD COLUMN address_id   BIGINT       COMMENT ''收货地址引用（下单时校验归属）'' AFTER user_type,
     ADD COLUMN receiver     VARCHAR(20)  COMMENT ''收货人快照（地址以后改删不影响历史订单）'' AFTER address_id,
     ADD COLUMN phone        VARCHAR(20)  COMMENT ''电话快照'' AFTER receiver,
     ADD COLUMN address_detail VARCHAR(200) COMMENT ''完整地址文本快照（省市区+详细）'' AFTER phone',
  'SELECT ''trade_order 地址列已存在，跳过'' AS msg');

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SHOW COLUMNS FROM trade_order LIKE 'address%';
