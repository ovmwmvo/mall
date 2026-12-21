#!/usr/bin/env bash
# M3：数据库备份（保留最近 7 份）
#
# ⚠️ 默认 MALL_DB_NAME=mall_pro / MALL_DB_USER=mall_app 是 M3 遗留值。
#    当前项目库是 mall_pro_learn / mall_system_learn，账号 mall_server / mall_system，
#    执行时请显式传入（见 docs/deploy/恢复演练记录-20261221.md）。
#
# 用法：
#   MALL_DB_PASSWORD=xxx bash docs/deploy/backup.sh
#   BACKUP_DIR=/var/backups/mall-pro MALL_DB_PASSWORD=xxx bash docs/deploy/backup.sh
set -euo pipefail

DB="${MALL_DB_NAME:-mall_pro}"
HOST="${MALL_DB_HOST:-127.0.0.1}"
PORT="${MALL_DB_PORT:-3306}"
USER="${MALL_DB_USER:-mall_app}"
PWD="${MALL_DB_PASSWORD:?请设置 MALL_DB_PASSWORD}"
OUT_DIR="${BACKUP_DIR:-./backups}"

mkdir -p "$OUT_DIR"
CNF="$(mktemp)"
# 临时 cnf 含明文口令，必须清掉；用绝对路径 /bin/rm 避开 PATH 里可能的 rm 包装/别名
cleanup_cnf() { if [ -x /bin/rm ]; then /bin/rm -f "$CNF"; else command rm -f "$CNF"; fi; }
trap cleanup_cnf EXIT
cat > "$CNF" <<EOF
[client]
user=${USER}
password=${PWD}
host=${HOST}
port=${PORT}
EOF
chmod 600 "$CNF"

STAMP="$(date +%Y%m%d_%H%M%S)"
FILE="${OUT_DIR}/${DB}_${STAMP}.sql"

# --single-transaction：InnoDB 一致性快照，不锁表
# --no-tablespaces：最小权限账号没有 PROCESS 权限，mysqldump 8 默认导 tablespaces 会报错
mysqldump --defaults-extra-file="$CNF" \
  --single-transaction --no-tablespaces --routines --triggers --set-gtid-purged=OFF \
  --default-character-set=utf8mb4 "$DB" > "$FILE"

gzip -f "$FILE"
echo "备份完成：${FILE}.gz ($(du -h "${FILE}.gz" | cut -f1))"

# 只保留最近 7 份
find "$OUT_DIR" -maxdepth 1 -name "${DB}_*.sql.gz" -mtime +7 -delete
echo "当前备份份数：$(find "$OUT_DIR" -maxdepth 1 -name "${DB}_*.sql.gz" | wc -l)"
