-- ============================================================
-- C 端收货地址：给已初始化的库补 member_address 表
-- 可重复执行（CREATE TABLE IF NOT EXISTS）
-- 新库跑 schema.sql 的不需要执行本文件
-- ============================================================

CREATE TABLE IF NOT EXISTS member_address (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0 COMMENT '所属租户',
  user_id BIGINT NOT NULL COMMENT '业主 id（member_user.id，不是 sys_user.id）',
  receiver VARCHAR(20) NOT NULL COMMENT '收货人姓名',
  phone VARCHAR(20) NOT NULL COMMENT '联系电话',
  province VARCHAR(50) NOT NULL COMMENT '省',
  city VARCHAR(50) NOT NULL COMMENT '市',
  district VARCHAR(50) NOT NULL COMMENT '区/县',
  detail VARCHAR(100) NOT NULL COMMENT '详细地址',
  is_default TINYINT DEFAULT 0 COMMENT '1默认 0普通（默认地址唯一由命令层先清后设保证）',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0,
  KEY idx_member (user_id)
) COMMENT='C端收货地址';

SHOW CREATE TABLE member_address;
