#!/usr/bin/env bash
# M3：生成 TLS 证书（开发 / 演练用自签；生产请换成 CA 签发的证书）
#
# 用法：
#   MALL_SSL_KEYSTORE_PASSWORD=changeit bash docs/deploy/generate-cert.sh ./certs/local.p12
set -euo pipefail

PASS="${MALL_SSL_KEYSTORE_PASSWORD:?请设置 MALL_SSL_KEYSTORE_PASSWORD}"
OUT="${1:-./certs/mall-pro.p12}"
CN="${MALL_SSL_CN:-localhost}"
DAYS="${MALL_SSL_DAYS:-365}"

mkdir -p "$(dirname "$OUT")"
keytool -genkeypair \
  -alias mallpro \
  -keyalg RSA -keysize 2048 \
  -storetype PKCS12 \
  -keystore "$OUT" \
  -storepass "$PASS" -keypass "$PASS" \
  -dname "CN=${CN}, OU=dev, O=mall-pro, L=SZ, ST=GD, C=CN" \
  -validity "$DAYS" \
  -noprompt

echo "自签证书已生成：$OUT"
echo "仅用于本地 / 演练。生产必须换成 CA 证书，并通过 MALL_SSL_KEYSTORE 等变量注入。"
