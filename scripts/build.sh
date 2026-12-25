#!/usr/bin/env bash
# 在项目根目录构建，依赖按 SHA-256 固定。默认仅生成对齐后的未签名 APK。
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
mode=${1:-unsigned}
case "$mode" in
    unsigned|release) ;;
    *) echo '用法: bash scripts/build.sh [unsigned|release]' >&2; exit 2 ;;
esac
framework=${FRAMEWORK_RES:-/usr/share/android-framework-res/framework-res.apk}
[[ -r "$framework" ]] || { echo '请用 FRAMEWORK_RES 指定 framework-res.apk 或 Android SDK 平台 android.jar' >&2; exit 1; }
mkdir -p build deps
tmp=$(mktemp -d build/run.XXXXXXXX)
trap 'rm -rf -- "$tmp"' EXIT

fetch() {
    local dest="deps/$1" url=$2 digest=$3
    if [[ ! -f "$dest" ]]; then
        curl --proto '=https' --proto-redir '=https' -fsSL "$url" -o "$tmp/$1"
        echo "$digest  $tmp/$1" | sha256sum -c -
        mv "$tmp/$1" "$dest"
    fi
    echo "$digest  $dest" | sha256sum -c -
}
fetch api-82.jar https://api.xposed.info/de/robv/android/xposed/api/82/api-82.jar f48c635f1c7469fdec0e00ad2ea0b7a6b2f5b55065784a35b7ca3a84615e8e25
fetch android.jar https://repo.maven.apache.org/maven2/com/google/android/android/4.1.1.4/android-4.1.1.4.jar 84072541cbb711eff89f7277100ff854929a446dba7ceb1b195c340e0b4fd3cb
fetch d8.jar https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.7.18/r8-8.7.18.jar 58366f77067207c39a17d469de7b05701d2877212a9c55201bcb0af43e59e903

mkdir "$tmp"/{classes,tests,dex}
javac -encoding UTF-8 --release 8 -Xlint:-options -proc:none -g:none \
    -cp deps/android.jar:deps/api-82.jar -d "$tmp/classes" src/dev/nativepicker/coloros/*.java
# 模拟 Android / Xposed 环境调用上一步编译的入口。测试替身不交给 D8。
javac -encoding UTF-8 --release 8 -Xlint:-options -proc:none -cp "$tmp/classes" \
    -d "$tmp/tests" tests/android/os/*.java tests/de/robv/android/xposed/{,callbacks/}*.java
java -ea -cp "$tmp/classes:$tmp/tests" de.robv.android.xposed.TestEntry

aapt2 compile --dir res -o "$tmp/res.zip"
aapt2 link -I "$framework" --manifest AndroidManifest.xml -A assets -o "$tmp/base.apk" "$tmp/res.zip"
java -Xmx384m -cp deps/d8.jar com.android.tools.r8.D8 --min-api 28 --release \
    --lib deps/android.jar --classpath deps/api-82.jar --output "$tmp/dex" \
    "$tmp/classes"/dev/nativepicker/coloros/*.class
(cd "$tmp/dex" && zip -q -0 -X ../base.apk classes.dex)
zipalign 4 "$tmp/base.apk" "$tmp/unsigned.apk"
zipalign -c 4 "$tmp/unsigned.apk"
if [[ "$mode" == unsigned ]]; then
    mv "$tmp/unsigned.apk" build/NativePicker-unsigned.apk
    echo '未签名产物 build/NativePicker-unsigned.apk'
    exit 0
fi

# 发布模式必须显式指定已有的密钥库，不生成替代签名。
: "${NP_KEYSTORE:?请指定原始签名密钥库}"
: "${NP_PASS_FILE:?请指定密钥库口令文件}"
version=$(aapt dump badging "$tmp/unsigned.apk" | sed -n "s/^package: .*versionName='\([^']*\)'.*/\1/p")
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
out="build/NativePicker-$version.apk"
[[ ! -e "$out" ]] || { echo "$out 已存在，请先保留旧包并移出该路径" >&2; exit 1; }
apksigner sign --ks "$NP_KEYSTORE" --ks-key-alias "${NP_ALIAS:-nativepicker}" \
    --ks-pass "file:$NP_PASS_FILE" --v1-signing-enabled false --v2-signing-enabled true \
    --v3-signing-enabled true --v4-signing-enabled false --out "$tmp/signed.apk" "$tmp/unsigned.apk"
bash scripts/check-signature.sh "$tmp/signed.apk"
zipalign -c 4 "$tmp/signed.apk"
mv "$tmp/signed.apk" "$out"
sha256sum "$out"
