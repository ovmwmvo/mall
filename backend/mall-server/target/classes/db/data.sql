-- ============================================================
-- mall-pro 初始数据
-- 密码 BCrypt("123456")：$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi
-- ============================================================
-- 运营平台 tenant_id=0，但 id 是自增列：MySQL 默认把插入的 0 当作"自动分配"
-- 这里必须开 NO_AUTO_VALUE_ON_ZERO，否则 id=0 会被换成 1，和下一行主键冲突
SET SQL_MODE = 'NO_AUTO_VALUE_ON_ZERO';

-- 两个租户：0=运营平台，1=示例商户
INSERT INTO sys_tenant (id, tenant_name, tenant_code, status) VALUES
(0, '运营平台', 'platform', 1),
(1, '示例商户', 'demo-shop', 1);

-- 超级管理员（租户0）
INSERT INTO sys_user (tenant_id, username, password, nickname, phone, status) VALUES
(0, 'admin', '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi', '超级管理员', '13800000000', 1);

-- 商户管理员（租户1）
INSERT INTO sys_user (tenant_id, username, password, nickname, phone, status) VALUES
(1, 'shopadmin', '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi', '商户管理员', '13900000000', 1);

-- 角色
INSERT INTO sys_role (id, tenant_id, role_name, role_key, sort, remark) VALUES
(1, 0, '超级管理员', 'super_admin', 1, '全部权限'),
(2, 1, '商户管理员', 'shop_admin', 1, '商户内部管理');

-- 用户-角色
INSERT INTO sys_user_role (tenant_id, user_id, role_id) VALUES
(0, 1, 1),
(1, 2, 2);

-- 菜单：系统管理 + 商品管理 + 订单管理 + 秒杀
INSERT INTO sys_menu (id, tenant_id, parent_id, menu_name, menu_type, path, component, permission, icon, sort) VALUES
(1, 0, 0, '系统管理', 'M', '/system', 'Layout', NULL, 'setting', 1),
(2, 0, 1, '用户管理', 'C', '/system/user', 'system/User', 'system:user:list', 'user', 1),
(3, 0, 1, '角色管理', 'C', '/system/role', 'system/Role', 'system:role:list', 'peoples', 2),
(4, 0, 1, '菜单管理', 'C', '/system/menu', 'system/Menu', 'system:menu:list', 'tree', 3),
(5, 0, 1, '租户管理', 'C', '/system/tenant', 'system/Tenant', 'system:tenant:list', 'office-build', 4),
(6, 0, 1, '审计日志', 'C', '/system/audit', 'system/Audit', 'system:audit:list', 'documentation', 5),
(10, 0, 0, '商品管理', 'M', '/goods', 'Layout', NULL, 'shopping', 2),
(11, 0, 10, '商品列表', 'C', '/goods/list', 'goods/List', 'goods:list', 'goods', 1),
(20, 0, 0, '订单管理', 'M', '/order', 'Layout', NULL, 'documentation', 3),
(21, 0, 20, '订单列表', 'C', '/order/list', 'order/List', 'order:list', 'list', 1),
(30, 0, 0, '秒杀管理', 'M', '/seckill', 'Layout', NULL, 'timer', 4),
(31, 0, 30, '秒杀配置', 'C', '/seckill/config', 'seckill/Config', 'seckill:config:list', 'timer', 1);

-- 角色-菜单：超管全给，商户管理员给商品/订单/秒杀
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id) VALUES
(0, 1, 1),(0, 1, 2),(0, 1, 3),(0, 1, 4),(0, 1, 5),(0, 1, 6),
(0, 1, 10),(0, 1, 11),(0, 1, 20),(0, 1, 21),(0, 1, 30),(0, 1, 31),
(1, 2, 10),(1, 2, 11),(1, 2, 20),(1, 2, 21),(1, 2, 30),(1, 2, 31);

-- 商品分类 + 商品
INSERT INTO goods_category (id, tenant_id, name, parent_id, sort) VALUES
(1, 1, '数码', 0, 1),
(2, 1, '家居', 0, 2);

INSERT INTO goods_spu (id, tenant_id, category_id, name, subtitle, price, stock, status) VALUES
(1, 1, 1, '手机', '旗舰款 秒杀专享', 1000.00, 5, 1),
(2, 1, 1, '平板', '轻薄办公', 2000.00, 3, 1),
(3, 1, 2, '耳机', '降噪蓝牙', 300.00, 20, 1);

-- 秒杀活动（第6期）：活动窗口前后各 1 小时，保证刚初始化完就能在前台抢
INSERT INTO seckill_activity (tenant_id, spu_id, seckill_price, total_stock, start_time, end_time, status) VALUES
(1, 1, 199.00, 100, DATE_SUB(NOW(), INTERVAL 1 HOUR), DATE_ADD(NOW(), INTERVAL 1 HOUR), 1);
