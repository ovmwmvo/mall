#!/usr/bin/env bash
# =====================================================================
# mall-pro-learn 最小权限 DB 账号（M3 · 2026-12-23）
#
# 与 docs/deploy/create-db-users.sh 的区别：那个是本体 mall-pro 的 mall_app /
# mall_migrate 演练脚本（库 mall_pro、账号 host='%'）。本脚本针对 learn 侧
# 真分库 + 四进程的现状，按「每个进程只拿它实际执行的 SQL 所需权限」授权。
#
# 授权矩阵（全部表级，不带任何库级 / 全局权限）：
#   mall_server  业务库 10 张表 DML + sys_audit_log(SELECT,INSERT) + sys_tenant(SELECT)
#   mall_system  system 库 5 张表 DML + 业务库 7 张表 DML + sys_audit_log(SELECT,INSERT,DELETE)
#   mall_job     goods_spu(SELECT,UPDATE) + seckill_activity(SELECT) + trade_order(SELECT,INSERT)
#
# 用法（口令来自 .env.local）：
#   set -a && . ./.env.local && set +a
#   bash docs/deploy/grant-least-privilege-learn.sh
#
# 幂等：先 REVOKE 再 GRANT，可重复执行；改权限不影响已建立的连接池。
# =====================================================================
set -euo pipefail

ROOT_PWD="${MALL_DB_ROOT_PASSWORD:?请设置 MALL_DB_ROOT_PASSWORD}"
SERVER_PWD="${MALL_DB_PASSWORD_SERVER:?请设置 MALL_DB_PASSWORD_SERVER}"
SYSTEM_PWD="${MALL_DB_PASSWORD_SYSTEM:?请设置 MALL_DB_PASSWORD_SYSTEM}"
JOB_PWD="${MALL_DB_PASSWORD_JOB:?请设置 MALL_DB_PASSWORD_JOB}"
HOST="${MALL_DB_HOST:-127.0.0.1}"
PORT="${MALL_DB_PORT:-3306}"
BIZ_DB="${MALL_DB_NAME:-mall_pro_learn}"
SYS_DB="${MALL_SYSTEM_DB_NAME:-mall_system_learn}"

CNF="./.tmp-grant-$$.cnf"
SQL="./.tmp-grant-$$.sql"
trap 'rm -f "$CNF" "$SQL"' EXIT
cat > "$CNF" <<EOF
[client]
user=root
password=${ROOT_PWD}
host=${HOST}
port=${PORT}
EOF
chmod 600 "$CNF"
MYSQL_BIN="${MYSQL_BIN:-mysql}"
command -v "$MYSQL_BIN" >/dev/null || { echo "找不到 mysql 客户端，请用 MYSQL_BIN 指定绝对路径"; exit 2; }
mysql_run() { "$MYSQL_BIN" --defaults-extra-file="$CNF" "$@"; }

# ---------------------------------------------------------------------
# 创建账号；REQUIRE SSL 与上一项的 verifyServerCertificate=true 配套：
# 账号侧强制 TLS，JDBC 侧强制校验证书链，双向都堵死明文 / 中间人。
# ---------------------------------------------------------------------
cat > "$SQL" <<SQL
CREATE USER IF NOT EXISTS 'mall_server'@'localhost' IDENTIFIED BY '${SERVER_PWD}' REQUIRE SSL;
CREATE USER IF NOT EXISTS 'mall_system'@'localhost' IDENTIFIED BY '${SYSTEM_PWD}' REQUIRE SSL;
CREATE USER IF NOT EXISTS 'mall_job'@'localhost'    IDENTIFIED BY '${JOB_PWD}'    REQUIRE SSL;
ALTER USER 'mall_server'@'localhost' IDENTIFIED BY '${SERVER_PWD}' REQUIRE SSL;
ALTER USER 'mall_system'@'localhost' IDENTIFIED BY '${SYSTEM_PWD}' REQUIRE SSL;
ALTER USER 'mall_job'@'localhost'    IDENTIFIED BY '${JOB_PWD}'    REQUIRE SSL;

-- ① mall_server：在线业务进程
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.goods_category     TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.goods_spu          TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.member_address     TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.member_user        TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.seckill_activity   TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.trade_cart         TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.trade_order        TO 'mall_server'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.trade_order_item   TO 'mall_server'@'localhost';
GRANT SELECT, INSERT                   ON ${BIZ_DB}.sys_audit_log    TO 'mall_server'@'localhost';
GRANT SELECT                           ON ${BIZ_DB}.sys_tenant       TO 'mall_server'@'localhost';

-- ② mall_system：system 域独占表 + 业务库共享的 sys_* 表
GRANT SELECT, INSERT, UPDATE, DELETE ON ${SYS_DB}.sys_menu       TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${SYS_DB}.sys_role       TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${SYS_DB}.sys_role_menu  TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${SYS_DB}.sys_user       TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${SYS_DB}.sys_user_role  TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.sys_menu       TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.sys_role       TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.sys_role_menu  TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.sys_tenant     TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.sys_user       TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${BIZ_DB}.sys_user_role  TO 'mall_system'@'localhost';
GRANT SELECT, INSERT, DELETE         ON ${BIZ_DB}.sys_audit_log  TO 'mall_system'@'localhost';

-- ③ mall_job：只跑批，不给在线业务的写能力；连 UPDATE trade_order 都不需要
--    （对账与补偿只读，订单创建只 INSERT，库存预减只 UPDATE goods_spu）
GRANT SELECT, UPDATE ON ${BIZ_DB}.goods_spu        TO 'mall_job'@'localhost';
GRANT SELECT         ON ${BIZ_DB}.seckill_activity TO 'mall_job'@'localhost';
GRANT SELECT, INSERT ON ${BIZ_DB}.trade_order      TO 'mall_job'@'localhost';

FLUSH PRIVILEGES;
SQL

# 清残留授权：MySQL 8 对「本来就不存在的授权」执行 REVOKE 会报 ERROR 1141，
# 所以逐条执行并忽略该错，保证脚本可重复跑（幂等）。
for u in mall_server mall_system mall_job; do
    mysql_run -e "REVOKE ALL PRIVILEGES ON *.* FROM '${u}'@'localhost';" 2>/dev/null || true
    mysql_run -e "REVOKE ALL PRIVILEGES ON ${BIZ_DB}.* FROM '${u}'@'localhost';" 2>/dev/null || true
done
mysql_run -e "REVOKE ALL PRIVILEGES ON ${SYS_DB}.* FROM 'mall_system'@'localhost';" 2>/dev/null || true

mysql_run < "$SQL"

echo "授权完成，复核："
for u in mall_server mall_system mall_job; do
    echo "--- ${u}@localhost"
    mysql_run -N -e "SHOW GRANTS FOR '${u}'@'localhost';" | sed 's/^/  /'
    mysql_run -N -e "SELECT ssl_type FROM mysql.user WHERE user='${u}' AND host='localhost';" | sed 's/^/  ssl_type: /'
done
