# NativePicker 的构建、签名与版本升级

[项目说明](../README.md) · [选图延迟分析](analysis.md) · [v1.2.0 发布页](https://github.com/Sharl210/NativePicker/releases/tag/v1.2.0)

## 构建 v1.2.0

使用 Linux、Bash、JDK 21、Android 资源打包工具、zipalign 和 apksigner。首版在 Debian 13 ARM64 上构建。以 Debian 13 为例，在已安装 Git 的环境中执行以下命令。

```sh
sudo apt-get install openjdk-21-jdk-headless aapt android-framework-res apksigner zipalign zip unzip curl ca-certificates
git clone --branch v1.2.0 https://github.com/Sharl210/NativePicker.git
cd NativePicker
bash scripts/build.sh
```

`build/NativePicker-unsigned.apk` 是已对齐的未签名包，不能直接安装。只想使用模块时，下载发布页的签名 APK 即可。

[构建脚本](../scripts/build.sh) 默认使用 Debian 的 `/usr/share/android-framework-res/framework-res.apk`。使用 Android SDK 时，把包含 `aapt`、`aapt2`、`zipalign`、`apksigner` 的 Build Tools 目录加入 PATH，并设置 `FRAMEWORK_RES` 指向平台的 `android.jar`。不同资源编译器或平台版本可能导致输出差异。

首次运行从原始分发站点获取 Xposed API 82、Android 编译桩 4.1.1.4 和 R8/D8 8.7.18。脚本校验三个 JAR 的 SHA-256，复用缓存时也会检查。编译桩只用于编译和解析类型。包的 minSdk 28、targetSdk 37 和版本由 [清单](../AndroidManifest.xml) 指定。

### 回调测试

`javac` 编译实际模块后，[测试入口](../tests/de/robv/android/xposed/TestEntry.java) 在 JVM 上用模拟的 Android 和 Xposed 接口调用模块。测试覆盖目标包、方法签名、错误的 authority 或方法名、异常和空结果、原标志为假、保留厂商版本字段、原始 Bundle 不变及重复调用。成功时输出 `PASS: actual compiled entry point + simulated Android/Xposed callbacks`。

[进程测试](../tests/de/robv/android/xposed/RepairTest.java)模拟相册在没有打开主页的情况下连续处理三批记录，并覆盖权限检查、批次间隔和图片通知合并。[队列测试](../tests/dev/nativepicker/coloros/QueueTest.java)覆盖同代次跨页、增量变更、断点续查、查询失败、入库复核、过期清理和数据库替换。三个测试组都通过后才会打包。

D8 只打包模块类。测试代码、Xposed API、密钥和构建工具不会进入 APK。测试没有启动 Android 系统服务，实际数据源需要按[实机对照方法](analysis.md)另行检查。

## 核对下载的 APK

把发布页的 `NativePicker-1.2.0.apk` 和 `SHA256SUMS` 存在同一目录，以下示例假定下载目录为 `$HOME/Downloads`，执行位置为项目根目录。

```sh
(cd "$HOME/Downloads" && sha256sum -c SHA256SUMS)
bash scripts/check-signature.sh "$HOME/Downloads/NativePicker-1.2.0.apk"
```

第一条校验文件内容。第二条使用 `apksigner verify` 验证签名，并核对包名与[自签名测试证书](../certs/NativePicker.pem)的指纹。也可以直接查看两端的证书。

```sh
apksigner verify --verbose --print-certs "$HOME/Downloads/NativePicker-1.2.0.apk"
keytool -printcert -file certs/NativePicker.pem
```

v1.2.0 的签名证书 SHA-256 为 `49f89b17ad2a30cdbf23b49255883fc21dfe7dc672f1f512dd015af7641ecce5`。首次下载时请从可信的发布渠道确认指纹。仓库里的 PEM 是从原始 APK 中导出的 X.509 公开证书，可用于验证签名。

## 对照源码和包内内容

在相同工具链上分别构建 v1.2.0 的未签名包和发行包，以下五个条目的解压内容逐字节一致。ZIP 时间戳、对齐填充和签名块另行处理，未签名包与签名包的整包散列会不同。

```bash
set -euo pipefail
signed="$HOME/Downloads/NativePicker-1.2.0.apk"
for name in AndroidManifest.xml resources.arsc res/drawable/ic_picker.xml assets/xposed_init classes.dex; do
    unzip -p build/NativePicker-unsigned.apk "$name" > build/compare-entry
    unzip -p "$signed" "$name" | cmp - build/compare-entry
    echo "一致 $name"
done
```

## 发行包与后续覆盖安装

维护者应把原始密钥库和口令分开、安全备份，放在仓库外。发布新版时保留包名 `dev.nativepicker.coloros`，提高 `versionCode`，更新 `versionName`，沿用原私钥。发布脚本接受已有的密钥库和口令文件路径，默认别名为 `nativepicker`。

```bash
export NP_KEYSTORE="$HOME/.signing/nativepicker.p12"
export NP_PASS_FILE="$HOME/.signing/nativepicker.pass"
bash scripts/build.sh release
```

脚本检查 APK 签名、证书、包名与 ZIP 对齐。证书不同会停止输出发行包。版本号的递增和真机覆盖安装由维护者在发版前核对。仅有公开证书无法重建原签名。私钥丢失后，即使从相同源码重新构建，一般也无法直接覆盖已安装的旧版。

自行维护分支时可使用自己的签名身份。请使用独立的包名，避免与本项目的发行包冲突，且不要同时激活两份相同的 Hook。
