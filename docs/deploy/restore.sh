#!/usr/bin/env bash
# M3：数据库恢复演练
#
# ⚠️ 默认 MALL_DB_NAME=mall_pro / MALL_DB_USER=mall_app 是 M3 遗留值。
#    当前项目库是 mall_pro_learn / mall_system_learn，账号 mall_server / mall_system，
#    执行时请显式传入；目标临时库要先手动 CREATE DATABASE（脚本不会建库）。
#    实测记录见 docs/deploy/恢复演练记录-20261221.md。
#
# 用法：
#   MALL_DB_PASSWORD=xxx bash docs/deploy/restore.sh <backup.sql.gz>
#   FORCE_RESTORE=yes MALL_DB_NAME=mall_pro_restore_test ... bash restore.sh <file>  # 非交互/演练到临时库
#
# ⚠️ 默认直接覆盖 MALL_DB_NAME 指向的库。演练时务必先指向临时库，
#    不要在不知道备份内容的情况下对生产库执行。
set -euo pipefail

FILE="${1:?用法: restore.sh <backup.sql.gz>}"
[ -f "$FILE" ] || { echo "备份文件不存在：$FILE" >&2; exit 1; }

DB="${MALL_DB_NAME:-mall_pro}"
HOST="${MALL_DB_HOST:-127.0.0.1}"
PORT="${MALL_DB_PORT:-3306}"
USER="${MALL_DB_USER:-mall_app}"
PWD="${MALL_DB_PASSWORD:?请设置 MALL_DB_PASSWORD}"

if [ "${FORCE_RESTORE:-no}" != "yes" ]; then
  echo "即将用 $FILE 覆盖数据库 $DB（$HOST:$PORT），此操作不可撤销。"
  read -r -p '确认请输入 yes：' ANSWER
  [ "$ANSWER" = "yes" ] || { echo "已取消"; exit 0; }
fi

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

# 先确认备份可读，再导入，避免 gzip 损坏时把库清空
gzip -t "$FILE"
echo "开始恢复到 $DB ..."
gunzip -c "$FILE" | mysql --defaults-extra-file="$CNF" --default-character-set=utf8mb4 "$DB"
echo "恢复完成：$DB <- $FILE"
