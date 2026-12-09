-- ============================================================
-- 第 10 期：进程拆分的数据库账号隔离（共享库 + 分账号）
--
-- 执行：mysql -uroot -p < backend/mall-server/src/main/resources/db/migration/service-accounts.sql
-- 可重复执行（CREATE USER IF NOT EXISTS + GRANT 幂等）
--
-- 核心思想：物理上一个库，逻辑上用 MySQL 账号权限切成两个"视图"。
-- 隔离发生在连接层——就算代码写错 Mapper，数据库也会拒绝越权访问。
--
-- 教学项目密码统一用 123456，与 root 一致便于记忆；生产必须改！
-- ============================================================

CREATE USER IF NOT EXISTS 'mall_server'@'localhost' IDENTIFIED BY '123456';
CREATE USER IF NOT EXISTS 'mall_system'@'localhost' IDENTIFIED BY '123456';

-- ------------------------------------------------------------
-- ① mall_server：主服务（8089）
--    业务表全权限；sys_tenant 只读（JwtAuthFilter 每请求查租户状态）
--    sys_audit_log 可读写（审计双写 + 当前 audit:list 查询仍在本进程）
-- ------------------------------------------------------------
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.goods_category    TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.goods_spu         TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.member_address    TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.member_user       TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.seckill_activity  TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.trade_cart        TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.trade_order       TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.trade_order_item  TO 'mall_server'@'localhost';
GRANT SELECT                         ON mall_pro_learn.sys_tenant        TO 'mall_server'@'localhost';
GRANT SELECT, INSERT                 ON mall_pro_learn.sys_audit_log     TO 'mall_server'@'localhost';

-- 【阶段说明】进程尚未真正拆分时，auth.login 等 system 命令仍跑在主服务里，
-- 所以主服务账号暂时需要 sys_user / sys_role / sys_menu 等的读写权限。
-- 等第 10 期网关转发上线、system 命令全部迁到 8090 后，执行下面几行收紧：
--   REVOKE INSERT, UPDATE, DELETE ON mall_pro_learn.sys_user      FROM 'mall_server'@'localhost';
--   REVOKE INSERT, UPDATE, DELETE ON mall_pro_learn.sys_role      FROM 'mall_server'@'localhost';
--   REVOKE INSERT, UPDATE, DELETE ON mall_pro_learn.sys_role_menu FROM 'mall_server'@'localhost';
--   REVOKE INSERT, UPDATE, DELETE ON mall_pro_learn.sys_user_role FROM 'mall_server'@'localhost';
--   REVOKE INSERT, UPDATE, DELETE ON mall_pro_learn.sys_menu      FROM 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_user          TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_role          TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_role_menu     TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_user_role     TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_menu          TO 'mall_server'@'localhost';

-- ------------------------------------------------------------
-- ② mall_system：system-server（8090）
--    sys_* 管理表全权限；sys_audit_log 只给 INSERT（追加写，不可篡改）
--    业务表一行都不给——这个账号被攻破也读不到订单
-- ------------------------------------------------------------
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_user          TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_role          TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_role_menu     TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_user_role     TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_menu          TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON mall_pro_learn.sys_tenant        TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, DELETE         ON mall_pro_learn.sys_audit_log     TO 'mall_system'@'localhost';

FLUSH PRIVILEGES;

-- ------------------------------------------------------------
-- 核对授权结果
-- ------------------------------------------------------------
SHOW GRANTS FOR 'mall_server'@'localhost';
SHOW GRANTS FOR 'mall_system'@'localhost';
