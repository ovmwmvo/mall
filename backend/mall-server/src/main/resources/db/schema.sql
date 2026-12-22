-- ============================================================
-- mall-pro 数据库表结构
-- 融合 ruoyi 的 RBAC + MicroCommunity 的多租户 + 商城交易链路
-- 所有业务表带 tenant_id；tenant_id=0 是运营平台
-- ============================================================

CREATE DATABASE IF NOT EXISTS mall_pro_learn DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE mall_pro_learn;

-- ---------- 多租户 ----------
CREATE TABLE IF NOT EXISTS sys_tenant (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_name VARCHAR(100) NOT NULL COMMENT '租户/商户名称',
  tenant_code VARCHAR(50) NOT NULL UNIQUE COMMENT '租户编码',
  status TINYINT DEFAULT 1 COMMENT '1正常 0停用',
  -- 三端体系配额（2026-12-09）：新租户由 TenantCreateCmd 传 50/500；
  -- 这里建表默认给大数，避免手工建库的老租户被误锁。平台 tenant 0 不受限。
  max_users INT NOT NULL DEFAULT 9999 COMMENT '后台账号数上限（sys_user）',
  max_members INT NOT NULL DEFAULT 9999 COMMENT '业主数上限（member_user）',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0
) COMMENT='租户表';

-- ---------- C 端业主（与后台 sys_user 彻底分开）----------
CREATE TABLE IF NOT EXISTS member_user (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL COMMENT '所属小区/商家（对应 sys_tenant.id）',
  username VARCHAR(50) NOT NULL COMMENT '登录手机号/账号',
  password VARCHAR(100) NOT NULL COMMENT 'BCrypt 加密',
  weak_password TINYINT(1) NOT NULL DEFAULT 0 COMMENT '1=仍是默认口令，登录/改密时维护（启动自检用）',
  nickname VARCHAR(50),
  phone VARCHAR(20),
  status TINYINT DEFAULT 1 COMMENT '1正常 0停用',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0,
  UNIQUE KEY uk_tenant_member_username (tenant_id, username)
) COMMENT='C端业主用户（独立于后台 sys_user）';

-- ---------- C 端收货地址（user_id 指向 member_user.id）----------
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

-- ---------- RBAC：用户 / 角色 / 菜单 ----------
CREATE TABLE IF NOT EXISTS sys_user (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0 COMMENT '所属租户',
  username VARCHAR(50) NOT NULL COMMENT '登录账号',
  password VARCHAR(100) NOT NULL COMMENT 'BCrypt 加密',
  weak_password TINYINT(1) NOT NULL DEFAULT 0 COMMENT '1=仍是默认口令，登录/改密时维护（启动自检用）',
  nickname VARCHAR(50),
  phone VARCHAR(20),
  email VARCHAR(100),
  status TINYINT DEFAULT 1 COMMENT '1正常 0停用',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0,
  UNIQUE KEY uk_tenant_username (tenant_id, username)
) COMMENT='用户表';

CREATE TABLE IF NOT EXISTS sys_role (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  role_name VARCHAR(50) NOT NULL COMMENT '角色名称',
  role_key VARCHAR(50) NOT NULL COMMENT '角色标识，如 admin',
  sort INT DEFAULT 0,
  status TINYINT DEFAULT 1,
  remark VARCHAR(200),
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0,
  UNIQUE KEY uk_tenant_rolekey (tenant_id, role_key)
) COMMENT='角色表';

CREATE TABLE IF NOT EXISTS sys_menu (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  parent_id BIGINT DEFAULT 0 COMMENT '父菜单id',
  menu_name VARCHAR(50) NOT NULL COMMENT '菜单名称',
  menu_type CHAR(1) DEFAULT 'C' COMMENT 'M目录 C菜单 F按钮',
  path VARCHAR(200) COMMENT '路由路径',
  component VARCHAR(200) COMMENT '前端组件',
  permission VARCHAR(100) COMMENT '权限标识，如 goods:list',
  icon VARCHAR(100),
  sort INT DEFAULT 0,
  visible TINYINT DEFAULT 1,
  status TINYINT DEFAULT 1,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0
) COMMENT='菜单/按钮表';

CREATE TABLE IF NOT EXISTS sys_user_role (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  user_id BIGINT NOT NULL,
  role_id BIGINT NOT NULL,
  UNIQUE KEY uk_user_role (tenant_id, user_id, role_id)
) COMMENT='用户-角色关联';

CREATE TABLE IF NOT EXISTS sys_role_menu (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  role_id BIGINT NOT NULL,
  menu_id BIGINT NOT NULL,
  UNIQUE KEY uk_role_menu (tenant_id, role_id, menu_id)
) COMMENT='角色-菜单关联';

-- ---------- 商品域 ----------
CREATE TABLE IF NOT EXISTS goods_category (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  name VARCHAR(50) NOT NULL,
  parent_id BIGINT DEFAULT 0,
  sort INT DEFAULT 0,
  status TINYINT DEFAULT 1,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0
) COMMENT='商品分类';

CREATE TABLE IF NOT EXISTS goods_spu (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  category_id BIGINT,
  name VARCHAR(200) NOT NULL,
  subtitle VARCHAR(300),
  main_image VARCHAR(300),
  price DECIMAL(10,2) NOT NULL COMMENT '展示价',
  stock INT DEFAULT 0 COMMENT '总库存（秒杀用）',
  status TINYINT DEFAULT 1 COMMENT '1上架 0下架',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0
) COMMENT='商品SPU';

-- ---------- 交易域 ----------
CREATE TABLE IF NOT EXISTS trade_cart (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  user_id BIGINT NOT NULL,
  spu_id BIGINT NOT NULL,
  quantity INT NOT NULL DEFAULT 1,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0,
  UNIQUE KEY uk_user_spu (tenant_id, user_id, spu_id)
) COMMENT='购物车';

CREATE TABLE IF NOT EXISTS trade_order (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  order_no VARCHAR(64) NOT NULL COMMENT '订单号',
  user_id BIGINT NOT NULL,
  user_type VARCHAR(10) NOT NULL DEFAULT 'admin' COMMENT 'admin后台账号 / member C端业主，防两套ID空间撞车',
  address_id BIGINT COMMENT '收货地址引用（下单时校验归属）',
  receiver VARCHAR(20) COMMENT '收货人快照（地址以后改删不影响历史订单）',
  phone VARCHAR(20) COMMENT '电话快照',
  address_detail VARCHAR(200) COMMENT '完整地址文本快照（省市区+详细）',
  total_amount DECIMAL(10,2) NOT NULL,
  pay_amount DECIMAL(10,2) NOT NULL,
  state VARCHAR(10) NOT NULL DEFAULT '1000' COMMENT '1000待支付 2000已支付 3000已发货 4000已完成 5000已取消',
  pay_time DATETIME,
  delivered_time DATETIME,
  seckill_key VARCHAR(120) COMMENT '秒杀幂等键 spuId:userId',
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0,
  UNIQUE KEY uk_order_no (order_no),
  UNIQUE KEY uk_seckill_key (seckill_key)
) COMMENT='订单主表';

CREATE TABLE IF NOT EXISTS trade_order_item (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  order_id BIGINT NOT NULL,
  spu_id BIGINT NOT NULL,
  spu_name VARCHAR(200),
  price DECIMAL(10,2) NOT NULL,
  quantity INT NOT NULL,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0
) COMMENT='订单明细';

-- ---------- 秒杀活动（第6期）----------
-- 秒杀库存和普通商品库存分开核算：一个 spu 同时只有一个进行中的活动。
CREATE TABLE IF NOT EXISTS seckill_activity (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  spu_id BIGINT NOT NULL,
  seckill_price DECIMAL(10,2) NOT NULL,
  total_stock INT NOT NULL,
  start_time DATETIME,
  end_time DATETIME,
  status TINYINT DEFAULT 1,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  deleted TINYINT DEFAULT 0,
  UNIQUE KEY uk_spu (spu_id)
) COMMENT='秒杀活动';

-- ---------- 审计日志 ----------
CREATE TABLE IF NOT EXISTS sys_audit_log (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL DEFAULT 0,
  service_code VARCHAR(100) COMMENT '命令标识',
  user_id BIGINT,
  username VARCHAR(50),
  params TEXT COMMENT '请求参数JSON',
  cost_ms BIGINT COMMENT '耗时毫秒',
  success TINYINT DEFAULT 1,
  error_msg VARCHAR(500),
  ip VARCHAR(50),
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
) COMMENT='请求审计日志';
