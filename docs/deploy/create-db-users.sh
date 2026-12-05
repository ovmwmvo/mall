#!/usr/bin/env bash
# M3：创建最小权限 DB 账号
#
# 应用账号只给 DML，不给 DDL / DROP / FILE / 全局权限；
# 建表迁移用单独的 mall_migrate 账号，二者职责分离。
#
# 用法：
#   MALL_DB_ROOT_PASSWORD=xxx MALL_APP_PASSWORD=yyy MALL_MIGRATE_PASSWORD=zzz \
#     bash docs/deploy/create-db-users.sh
set -euo pipefail

ROOT_PWD="${MALL_DB_ROOT_PASSWORD:?请设置 MALL_DB_ROOT_PASSWORD}"
APP_PWD="${MALL_APP_PASSWORD:?请设置 MALL_APP_PASSWORD}"
MIGRATE_PWD="${MALL_MIGRATE_PASSWORD:-$APP_PWD}"
DB="${MALL_DB_NAME:-mall_pro}"
HOST="${MALL_DB_HOST:-127.0.0.1}"
PORT="${MALL_DB_PORT:-3306}"

# 用临时 defaults 文件传口令，避免出现在进程列表 / shell 历史里
CNF="$(mktemp)"
trap 'rm -f "$CNF"' EXIT
cat > "$CNF" <<EOF
[client]
user=root
password=${ROOT_PWD}
host=${HOST}
port=${PORT}
EOF
chmod 600 "$CNF"

mysql --defaults-extra-file="$CNF" <<SQL
CREATE USER IF NOT EXISTS 'mall_app'@'%' IDENTIFIED BY '${APP_PWD}';
CREATE USER IF NOT EXISTS 'mall_migrate'@'%' IDENTIFIED BY '${MIGRATE_PWD}';

-- 先清掉全局授权，再只补本库 DML —— 保证最小权限，不会留下隐式全局权限
REVOKE ALL PRIVILEGES ON *.* FROM 'mall_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON ${DB}.* TO 'mall_app'@'%';

-- 迁移账号才允许 DDL，且仅限本库
REVOKE ALL PRIVILEGES ON *.* FROM 'mall_migrate'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, DROP, INDEX ON ${DB}.* TO 'mall_migrate'@'%';

FLUSH PRIVILEGES;
SQL

echo "已创建/更新账号：mall_app（仅 DML）、mall_migrate（DDL，仅 ${DB} 库）"
echo "应用连接请使用 mall_app，并把 MALL_DB_USER/MALL_DB_PASSWORD 改为对应值。"
