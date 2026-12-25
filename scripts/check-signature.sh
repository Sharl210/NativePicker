#!/usr/bin/env bash
# 只验证已签名的包。直接使用仓库里的公开证书，无需访问密钥库。
set -euo pipefail
export LC_ALL=C
apk=${1:?用法: bash scripts/check-signature.sh 路径.apk}
cert="$(dirname "$0")/../certs/NativePicker.pem"
expected=$(sed '/^-----/d' "$cert" | base64 -d | sha256sum | awk '{print $1}')
report=$(apksigner verify --verbose --print-certs "$apk")
actual=$(awk '/^Signer #[0-9]+ certificate SHA-256 digest: / {print $NF}' <<<"$report")
if [[ -z "$actual" || "$actual" != "$expected" ]]; then
    echo '签名不匹配，停止发布。请核对原始签名密钥。' >&2
    exit 1
fi
package=$(aapt dump badging "$apk" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
[[ "$package" == dev.nativepicker.coloros ]] || { echo '包名不匹配' >&2; exit 1; }
echo "已验证 $package 的 APK 签名及证书 SHA-256  $actual"
