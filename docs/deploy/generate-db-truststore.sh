#!/usr/bin/env bash
# =====================================================================
# MySQL TLS truststore 生成（M3 · 2026-12-23）
#
# 背景：useSSL=true 只是加密，Connector/J 默认 verifyServerCertificate=false，
#       不校验服务端证书，中间人可以用自签证书冒充数据库。
#       本脚本从 MySQL 的 TLS 握手里取出自签 CA，生成仅含「受信任证书」的
#       PKCS12 truststore（无私钥），供 JDBC 的 trustCertificateKeyStore* 参数使用。
#
# 为什么走握手抓证书而不是直接读 MySQL 的 ca.pem：
#   MySQL 8 自动生成的证书在 C:\ProgramData\MySQL\...\Data\（受保护目录），
#   s_client -starttls mysql 拿到的是同一条链，且不依赖本机文件权限。
#   生产换成正式 CA 时，直接用该 CA 的 PEM 调 keytool -importcert 即可。
#
# 用法（口令来自 .env.local，不进脚本、不进仓库）：
#   set -a && . ./.env.local && set +a
#   bash docs/deploy/generate-db-truststore.sh
#   bash docs/deploy/generate-db-truststore.sh /path/to/other-truststore.p12
#
# 生成后确认 .env.local 里有：
#   MALL_DB_TRUSTSTORE_PASSWORD=<生成 truststore 用的口令>
#   MALL_DB_TRUSTSTORE_URL=file:/<绝对路径>/certs/mysql-truststore.p12
# 四个后端模块的 URL 会读这两个变量（无默认值，缺失即启动失败）。
# =====================================================================
set -euo pipefail

PASS="${MALL_DB_TRUSTSTORE_PASSWORD:?请设置 MALL_DB_TRUSTSTORE_PASSWORD}"
HOST="${MALL_DB_HOST:-127.0.0.1}"
PORT="${MALL_DB_PORT:-3306}"
OUT="${1:-./certs/mysql-truststore.p12}"
ALIAS="${MALL_DB_TRUSTSTORE_ALIAS:-mysql-ca}"

command -v openssl >/dev/null || { echo "缺少 openssl"; exit 2; }
command -v keytool  >/dev/null || { echo "缺少 keytool（JDK bin 要进 PATH）"; exit 2; }

CHAIN="$(mktemp)"
CA="$(mktemp)"
trap 'rm -f "$CHAIN" "$CA"' EXIT

# -starttls mysql 是 openssl 1.1.1+ 支持的 MySQL 协议升级握手
timeout 20 openssl s_client -starttls mysql -connect "${HOST}:${PORT}" -showcerts </dev/null 2>/dev/null > "$CHAIN" || {
    echo "连不上 ${HOST}:${PORT} 的 MySQL TLS 握手，确认 MySQL 已启动且 have_ssl=YES"; exit 2;
}

# 取链上最后一张证书 = 签发服务端证书的自签 CA（MySQL 8 自动生成链只有 2 张）
python - "$CHAIN" "$CA" <<'PY'
import re, sys
text = open(sys.argv[1], encoding='utf-8', errors='ignore').read()
certs = re.findall(r'-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----', text, re.S)
if len(certs) < 2:
    sys.exit('握手未返回完整证书链（至少 2 张），请检查 MySQL ssl_* 配置')
open(sys.argv[2], 'w', encoding='utf-8').write(certs[-1].strip() + '\n')
PY

mkdir -p "$(dirname "$OUT")"
# trustedCertEntry：只有公钥证书，没有私钥，口令仅做完整性校验
keytool -importcert -noprompt -alias "$ALIAS" -file "$CA" \
    -keystore "$OUT" -storetype PKCS12 -storepass "$PASS"

echo "已生成：$OUT（别名 $ALIAS，PKCS12 trustedCertEntry）"
openssl x509 -in "$CA" -noout -subject -dates
echo
echo "证书指纹（可与 MySQL 侧 ca.pem 对照）："
keytool -list -keystore "$OUT" -storetype PKCS12 -storepass "$PASS" | grep -i "SHA-256\|mysql-ca" || true
echo
echo "注意：证书轮换（MySQL 重新生成 ca.pem / server-cert.pem）后必须重跑本脚本，"
echo "      否则 JDBC 链校验会失败、连接池起不来。"
