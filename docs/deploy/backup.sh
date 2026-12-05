#!/usr/bin/env bash
# M3：数据库备份（保留最近 7 份）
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
trap 'rm -f "$CNF"' EXIT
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
