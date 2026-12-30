# NativePicker · 原生选图

**让 Android 照片选择器在部分 ColorOS / realme 设备上使用系统自带的本地媒体源。** 如果选图页已经有了新图，系统相册里却迟迟看不到，v1.2.0 还会在支持的相册版本上分批补查漏图。

[下载 v1.2.0 APK](https://github.com/Sharl210/NativePicker/releases/download/v1.2.0/NativePicker-1.2.0.apk) · [版本说明](https://github.com/Sharl210/NativePicker/releases/tag/v1.2.0) · [完整排查记录](docs/analysis.md) · [编译与签名](docs/build.md) · [MIT](LICENSE)

> **兼容范围**　相册补查只在 ColorOS 相册 **17.31.17（170310170）** 的主进程中运行。其他版本仍会尝试原生选图切换。realme RMX5200（Android 17）上已确认 v1.0.0 能切换数据源。v1.2.0 的连续补查和断点恢复已通过模拟测试，真机后台运行效果待验证。

## 适用场景

刚截完图或保存完图片，在一些应用里选不到它。打开系统相册，等图片刷出来，再回去就能选。QQ 等应用自带的选图页可能表现正常。

我们在一台 realme 上发现，系统照片选择器的本地数据来自 **ColorOS 相册**。相册维护自己的索引。即使系统媒体库已经有了这张图，选择器仍可能查不到。NativePicker 让系统有机会改走 Android 自带的数据源，少等一层相册同步。

| 正在使用的页面或图片状态 | v1.2.0 的作用 |
| --- | --- |
| Android Photo Picker，当前本地源为 ColorOS 相册 | 目标场景。申请切换到 Android 原生本地源 |
| 主存储的图片已进入 MediaStore，ColorOS 相册缺少对应记录 | 分批核对最近 30 天加入的图片，请相册补收符合条件的漏图 |
| ColorOS 相册自己的选图页、文件管理器、应用内置选图页 | 不改这些页面的查询逻辑。使用相册索引的页面可能随入库更新 |
| 截图仍在写入，处于 `IS_PENDING=1` | 等待保存组件完成提交。模块不会强行公开半成品 |
| 文件已落盘，但 MediaStore 里还没有记录 | 不主动扫描文件，也不补写数据库 |
| 原本就在用 Android 原生本地源 | 仍可在支持的相册版本上补查漏图 |

## 安装与恢复

1. 需要支持传统 Xposed API 82 的 LSPosed 环境。下载并安装 [NativePicker-1.2.0.apk](https://github.com/Sharl210/NativePicker/releases/download/v1.2.0/NativePicker-1.2.0.apk)。已安装同签名的 v1.0.0 或 v1.1.0 测试版可直接覆盖安装。模块没有桌面入口。
2. 打开 LSPosed 的模块列表，启用 **NativePicker · 原生选图**。
3. 只勾选推荐作用域 **相册**（`com.coloros.gallery3d`）。无需勾选系统框架、媒体存储、照片选择器或其他应用。
4. **先重启相册，再重启系统媒体选择器（Android Photo Picker）。** 不方便分别重启时，也可以保存当前工作后重启手机。
5. 重新打开系统选图页，按[下方说明](#判断是否生效)检查当前数据源。
6. 用同一个应用保存一张新图，不打开相册，直接调出 Android 照片选择器比较。截图和普通保存请分开测。
7. 再打开系统相册，确认同一张图是否也能看到。两处使用的索引可能不同，需分别验证。

切换可能影响厂商相册分组、排序或仅在厂商相册中可见的条目。如果选图异常，在 LSPosed 停用模块并重启。无需清除相册数据或重建媒体库。

## 相册补查

相册主进程启动后，模块在低优先级后台线程上工作。每批最多核对 **32 张**，上一批完成约 **2 秒**后继续下一批。**不用反复打开相册。** 切换到其他应用后，只要相册进程还能运行，任务就会继续。系统冻结进程时暂停，进程被结束后等下次启动再从断点继续。模块不主动拉起或保活相册。

首次安装或从旧版升级时，模块按系统媒体库的加入时间回查最近 **30 天**，已有相册记录的图片不会再次提交。之后只处理新增、变更、未完成和待复核的记录。没有待办时停止查询，收到图片变更通知或回到相册主页时再检查。媒体库重建或断点失效时会重新建立进度。

补查只涉及主存储中已发布的本地图片。模块会跳过回收站、隐藏路径、受 `.nomedia` 保护的目录及相册已记录删除的条目。视频、超过 30 天的旧图、尚未进入系统媒体库的文件不在范围内。

在 LSPosed 日志里搜索 `[NativePicker] repair`。首次有多批历史图片时，可在离开相册后观察是否继续出现 `history`。后续的 `changes` 和 `continue` 对应变更及其后续批次，`verify` 对应复核。每行的 `submitted` 是已请求相册补收的数量，`confirmed` 是本批重新查到相册记录的待复核数量。是否能在界面看到仍以相册显示为准。

## 判断是否生效

**如果只重启了相册，查询结果可能仍指向 ColorOS 相册。** MediaProvider 在初始化时选择本地数据源，运行期间可能沿用之前的选择。请再重启系统媒体选择器，重新打开选图页复查。无需把媒体选择器加入 LSPosed 作用域。

打开 Android 照片选择器后，任选一种方式查询当前数据源。两条命令都只读取系统状态。

**电脑端 ADB**

```sh
adb shell 'dumpsys activity provider media | grep -F "mLocalProvider="'
```

**手机端 Root 终端**

```sh
dumpsys activity provider media | grep -F "mLocalProvider="
```

### 实机对照（realme RMX5200）

启用模块后只重启相册，两行仍指向 ColorOS 相册。

```text
mLocalProvider=com.coloros.gallery3d.photopicker
mLocalProvider=com.coloros.gallery3d.photopicker
```

再重启系统媒体选择器，两行都变为 Android 原生本地源。

```text
mLocalProvider=com.android.providers.media.photopicker
mLocalProvider=com.android.providers.media.photopicker
```

这台设备的 Picker 数据库和同步控制器各输出一行。**两行都指向 Android 原生本地源，才与本次切换成功的结果一致。** 如果两行不一致或没有输出，仅凭这次查询无法确认切换成功。

在 LSPosed 日志中搜索 `[NativePicker]`。`Gallery availability hook registered` 表示已注册回调。`isGalleryDataValid: gallery_data_is_available=false` 表示进程内首次改写成功。**判断切换看实际数据源，判断体验看新图何时出现在同一个选图页。** 固件更新后如果出现 `Gallery hook unavailable`，请停止使用并检查接口版本。

## 工作原理

MediaProvider 初始化时，向相册询问 `isGalleryDataValid`。这版固件在回答为假时，会选择 `com.android.providers.media.photopicker`。模块只在指定相册类的四参数 `call` 方法返回后，检查目标 authority 和方法名。原结果为真时，复制返回的 `Bundle`，把 `gallery_data_is_available` 改为 `false`，保留版本号及其他字段。

相册补查使用相册已有的图片读取权限，通过系统和相册的内容提供程序核对媒体 ID、路径等元数据，检查文件是否存在、大小是否一致。发现缺失后，将 ID 交给相册自己的同步接口。模块不直接写入媒体数据库，不读取图片内容，不申请额外权限。进度保存在相册私有的非备份目录，不保存图片路径或内容。详见[模块入口](src/dev/nativepicker/coloros/PickerHook.java)、[补查逻辑](src/dev/nativepicker/coloros/RecentImages.java)、[作用域](res/values/values.xml)和[清单](AndroidManifest.xml)。

[分析文档](docs/analysis.md) 记录了如何区分选图入口、为什么最慢的一次截图等了 5.267 秒、怎样关联三份索引，以及哪些解释还缺少实机对照。

## 版本与校验

排查环境为 realme RMX5200、Android 17（API 37）、ColorOS 相册 17.31.17、系统截图 17.11.8、LSPosed 2.2.3（7984）。APK 最低安装版本为 API 28。不同固件的相册类名、查询参数和回退行为可能不同。

| v1.2.0 | 值 |
| --- | --- |
| 包名 | `dev.nativepicker.coloros` |
| versionCode | `3` |
| APK SHA-256 | `f90eaa69f138b0665bdd47665f4ad5d561286f84c58eebca36130519497783a5` |
| 签名证书 SHA-256 | `49f89b17ad2a30cdbf23b49255883fc21dfe7dc672f1f512dd015af7641ecce5` |

[公开测试证书](certs/NativePicker.pem) 可用于核对发布者签名。后续覆盖安装需要保持相同包名、使用原签名密钥，并递增 `versionCode`。自行签名的版本通常无法直接覆盖这里的发行包。详情见 [构建、验证与版本升级](docs/build.md)。

## 反馈

[提交 Issue](https://github.com/Sharl210/NativePicker/issues/new) 时请附机型、系统和相册版本、选图页组件名、启用前后的 `mLocalProvider`，并说明是普通保存还是截图、提交后等了多久。只需相关字段，无需上传私人照片、完整数据库或系统日志。
