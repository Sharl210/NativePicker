# NativePicker · 原生选图

**让 Android 照片选择器在部分 ColorOS / realme 设备上使用系统自带的本地媒体源。** 适用于图片已保存并进入系统媒体库，选图时却还要先打开一次系统相册的情况。

[下载 v1.0.0 APK](https://github.com/Sharl210/NativePicker/releases/download/v1.0.0/NativePicker-1.0.0.apk) · [版本说明](https://github.com/Sharl210/NativePicker/releases/tag/v1.0.0) · [完整排查记录](docs/analysis.md) · [编译与签名](docs/build.md) · [MIT](LICENSE)

> **验证范围**　已在实机确认原系统的数据源配置与截图提交时间，已完成源码构建、模拟回调测试和 APK 签名验证。v1.0.0 还没有在真机启用后做前后对照。能否切换数据源、是否缩短等待时间，需要在目标固件上验证。

## 适用场景

刚截完图或保存完图片，在一些应用里选不到它。打开系统相册，等图片刷出来，再回去就能选。QQ 等应用自带的选图页可能表现正常。

我们在一台 realme 上发现，系统照片选择器的本地数据来自 **ColorOS 相册**。相册维护自己的索引。即使系统媒体库已经有了这张图，选择器仍可能查不到。NativePicker 让系统有机会改走 Android 自带的数据源，少等一层相册同步。

| 正在使用的页面或图片状态 | v1.0.0 的作用 |
| --- | --- |
| Android Photo Picker，当前本地源为 ColorOS 相册 | 目标场景。申请切换到 Android 原生本地源 |
| ColorOS 相册自己的选图页、文件管理器、应用内置选图页 | 不改这些页面的查询或刷新行为 |
| 截图仍在写入，处于 `IS_PENDING=1` | 等待保存组件完成提交。模块不会强行公开半成品 |
| 文件已落盘，但 MediaStore 里还没有记录 | 不主动扫描文件，也不补写数据库 |
| 原本就在用 Android 原生本地源 | 通常没有额外收益 |

## 安装与恢复

1. 需要支持传统 Xposed API 82 的 LSPosed 环境。下载并安装 [NativePicker-1.0.0.apk](https://github.com/Sharl210/NativePicker/releases/download/v1.0.0/NativePicker-1.0.0.apk)。模块没有桌面入口。
2. 打开 LSPosed 的模块列表，启用 **NativePicker · 原生选图**。
3. 只勾选推荐作用域 **相册**（`com.coloros.gallery3d`）。无需勾选系统框架、媒体存储、照片选择器或其他应用。
4. 保存当前工作后重启手机，让相册重新加载模块、媒体服务重新选择数据源。
5. 用同一个应用保存一张新图，不打开相册，直接调出 Android 照片选择器比较。截图和普通保存请分开测。

切换可能影响厂商相册分组、排序或仅在厂商相册中可见的条目。如果选图异常，在 LSPosed 停用模块并重启。无需清除相册数据或重建媒体库。

## 判断是否生效

有 ADB 的用户可在启用前后分别打开一次 Android 照片选择器，然后运行以下只读查询。在有权限的手机终端里也可直接运行 `dumpsys` 部分。

```sh
adb shell 'dumpsys activity provider media | grep -F "mLocalProvider="'
```

| 读到的值 | 含义 |
| --- | --- |
| `com.coloros.gallery3d.photopicker` | 当前仍由 ColorOS 相册提供本地数据 |
| `com.android.providers.media.photopicker` | 当前使用 Android 原生本地源 |

在本次研究的系统上，Picker 数据库和同步控制器各输出一行。两处都要检查。没有输出时，仅凭这一条命令无法判断。

在 LSPosed 日志中搜索 `[NativePicker]`。`Gallery availability hook registered` 表示已注册回调。`isGalleryDataValid: gallery_data_is_available=false` 表示进程内首次改写成功。**判断切换看实际数据源，判断体验看新图何时出现在同一个选图页。** 固件更新后如果出现 `Gallery hook unavailable`，请停止使用并检查接口版本。

## 工作原理

MediaProvider 初始化时，向相册询问 `isGalleryDataValid`。这版固件在回答为假时，会选择 `com.android.providers.media.photopicker`。模块只在指定相册类的四参数 `call` 方法返回后，检查目标 authority 和方法名。原结果为真时，复制返回的 `Bundle`，把 `gallery_data_is_available` 改为 `false`，保留版本号及其他字段。

模块不改系统 APK，不读写图片或媒体数据库，不申请联网、存储或照片权限。LSPosed 仍会将代码加载进相册进程，建议先阅读 [完整入口源码](src/dev/nativepicker/coloros/PickerHook.java)、[作用域](res/values/values.xml) 和 [清单](AndroidManifest.xml)。

[分析文档](docs/analysis.md) 记录了如何区分选图入口、为什么最慢的一次截图等了 5.267 秒、怎样关联三份索引，以及哪些解释还缺少实机对照。

## 版本与校验

排查环境为 realme RMX5200、Android 17（API 37）、ColorOS 相册 17.31.17、系统截图 17.11.8、LSPosed 2.2.3（7984）。APK 最低安装版本为 API 28。不同固件的相册类名、查询参数和回退行为可能不同。

| v1.0.0 | 值 |
| --- | --- |
| 包名 | `dev.nativepicker.coloros` |
| APK SHA-256 | `f02ed7b54444d4fc2f55dc591bb66d539cdc99572e49298fdcdc5a55884b7d0b` |
| 签名证书 SHA-256 | `49f89b17ad2a30cdbf23b49255883fc21dfe7dc672f1f512dd015af7641ecce5` |

[公开测试证书](certs/NativePicker.pem) 可用于核对发布者签名。后续覆盖安装需要保持相同包名、使用原签名密钥，并递增 `versionCode`。自行签名的版本通常无法直接覆盖这里的发行包。详情见 [构建、验证与版本升级](docs/build.md)。

## 反馈

[提交 Issue](https://github.com/Sharl210/NativePicker/issues/new) 时请附机型、系统和相册版本、选图页组件名、启用前后的 `mLocalProvider`，并说明是普通保存还是截图、提交后等了多久。只需相关字段，无需上传私人照片、完整数据库或系统日志。
