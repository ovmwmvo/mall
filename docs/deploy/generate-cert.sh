#!/usr/bin/env bash
# TLS 证书生成（开发 / 演练用自签；生产请换成 CA 签发的证书）
#
# 用法：
#   MALL_SSL_KEYSTORE_PASSWORD=changeit bash docs/deploy/generate-cert.sh ./certs/mall-pro.p12
#
# 域名确定了再生成一次，把域名塞进 SAN（浏览器/客户端只认 SAN，不认 CN，
# 这是现在最容易踩的一坑：CN 写对了、SAN 没有，照样报证书不匹配）：
#   MALL_SSL_CN=api.example.com \
#   MALL_SSL_SAN=dns:api.example.com,dns:www.example.com \
#   MALL_SSL_KEYSTORE_PASSWORD=changeit \
#   bash docs/deploy/generate-cert.sh ./certs/mall-pro.p12
#
# 生成后与应用侧的对照关系（application-ssl.yml）：
#   MALL_SSL_KEYSTORE           → $OUT（容器里是 file:/app/certs/xxx.p12）
#   MALL_SSL_KEYSTORE_PASSWORD  → $PASS
#   MALL_SSL_KEY_ALIAS          → 下面的 $ALIAS
set -euo pipefail

PASS="${MALL_SSL_KEYSTORE_PASSWORD:?请设置 MALL_SSL_KEYSTORE_PASSWORD}"
OUT="${1:-./certs/mall-pro.p12}"
CN="${MALL_SSL_CN:-localhost}"
DAYS="${MALL_SSL_DAYS:-365}"
ALIAS="${MALL_SSL_KEY_ALIAS:-mallpro}"

# SAN 默认值：本地能连通的几种写法都给上，免得换 localhost / 127.0.0.1 就重签
SAN="${MALL_SSL_SAN:-dns:${CN},ip:127.0.0.1}"
[ "$CN" != "localhost" ] && SAN="${SAN},dns:localhost"
# 域名只给了裸名（没写 dns:/ip: 前缀）时自动补 dns:，省得手滑
case "$SAN" in
  dns:*|ip:*) : ;;
  *) SAN="dns:$(echo "$SAN" | sed 's/,/,dns:/g')" ;;
esac

mkdir -p "$(dirname "$OUT")"
keytool -genkeypair \
  -alias "$ALIAS" \
  -keyalg RSA -keysize 2048 \
  -storetype PKCS12 \
  -keystore "$OUT" \
  -storepass "$PASS" -keypass "$PASS" \
  -dname "CN=${CN}, OU=dev, O=mall-pro, L=SZ, ST=GD, C=CN" \
  -ext "SAN=${SAN}" \
  -validity "$DAYS" \
  -noprompt

echo "自签证书已生成：$OUT"
echo "别名：$ALIAS   SAN：$SAN"
echo "仅用于本地 / 演练。生产必须换成 CA 证书（fullchain → PKCS12），"
echo "并通过 MALL_SSL_KEYSTORE / MALL_SSL_KEYSTORE_PASSWORD 注入。"
echo
echo "CA 证书转 PKCS12（生产常用）：
  openssl pkcs12 -export -name mallpro -inkey privkey.pem -in fullchain.pem \\
    -out mall-pro.p12 -passout pass:\$MALL_SSL_KEYSTORE_PASSWORD"
