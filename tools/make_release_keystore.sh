#!/bin/bash
# 生成正式发布签名密钥库（只需运行一次，之后长期复用）
# 用法：bash tools/make_release_keystore.sh [密钥库密码]
#
# 重要：release.jks 一旦丢失，已发布版本将无法覆盖升级，务必自行备份。
set -e
P="$(cd "$(dirname "$0")/.." && pwd)"
KS="$P/release.jks"
PASS="${1:-odoodo}"

if [ -f "$KS" ]; then
  echo "已存在 $KS，不覆盖。如需重建请先手动备份并删除。"
  exit 0
fi

export PATH="/opt/homebrew/opt/openjdk/bin:$PATH"
keytool -genkeypair -v -keystore "$KS" -alias odo -keyalg RSA -keysize 2048 \
  -validity 10950 -storepass "$PASS" -keypass "$PASS" \
  -dname "CN=YadeaOdo, OU=Personal, O=YadeaOdo, L=Chengdu, ST=Sichuan, C=CN"

echo
echo "== 完成：$KS =="
echo "== 正式签名指纹（申请高德 Key 时填这两个）=="
keytool -list -v -keystore "$KS" -storepass "$PASS" -alias odo 2>/dev/null \
  | grep -E "SHA1|SHA-1|SHA256|SHA-256"