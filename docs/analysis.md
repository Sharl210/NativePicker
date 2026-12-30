# 新图延迟出现的排查记录与 NativePicker 的作用范围

[项目说明](../README.md) · [模块入口](../src/dev/nativepicker/coloros/PickerHook.java) · [构建验证](build.md)

## 观察到的现象

在 realme RMX5200 上，刚保存图片或完成截图后，一些应用调出的选图页没有新图。先去系统相册，等新图刷出来，再返回选图页，往往就能找到。QQ 自带选图页的表现不同。

这里至少涉及三个时间点。文件有内容、系统把图片发布给其他应用、选图界面画出缩略图，三者可能相隔数秒。后面分别用 **媒体服务日志** 确认发布过程，用 **系统配置和数据库** 判断数据源，用 **已安装 APK 的代码** 解释行为。前四节的耗时样本来自启用模块前的系统。

### 样本环境

| 组件 | 研究版本 |
| --- | --- |
| 系统 | realme RMX5200，Android 17 / API 37 |
| ColorOS 相册 | `com.coloros.gallery3d`，17.31.17 |
| 截图 | `com.oplus.screenshot`，17.11.8 |
| MediaProvider | `com.android.providers.media.module`，版本名 17 |
| 照片选择器 | `com.android.photopicker`，与 MediaProvider 同属设备上 CP2A.260605.016 模块版本 |
| LSPosed | 2.2.3（7984） |

这些编号用于定位代码版本。其他固件可能替换组件、路由或接口。

## 1. 先确认真正接收图片请求的应用

对同一台机器查询各 Intent 的默认处理组件，再把结果与活动切换记录对照。实际操作里，多个看似相同的“选图片”按钮走了不同路径。

| 请求 | 本机观察到的入口 | 与模块的关系 |
| --- | --- | --- |
| `android.provider.action.PICK_IMAGES`，`image/*` | `com.android.photopicker/.MainActivity` | 模块针对该路径的本地数据源 |
| `android.intent.action.GET_CONTENT`，`image/*` | DocumentsUI 的 `TrampolineActivity` | 可能转到 Photo Picker，也可能继续走文件选择器 |
| `android.intent.action.PICK`，仅指定 `image/*` | 相册的 `SelectionActivity` | 厂商自己的选图页 |
| `android.intent.action.OPEN_DOCUMENT`，OPENABLE，`image/*` | ColorOS 文件管理器的 `PickerActivity` | 文件选择器 |

在一次用户操作中，活动顺序是 `TrampolineActivity → PickActivity → SelectionActivity`。另一次，从系统调出 `PICK_IMAGES` 后，事件日志确认 `com.android.photopicker/.MainActivity` 获得焦点。只看按钮名称容易把两个入口混在一起。传入 URI、MIME 类型、调用方和 ROM 也会影响路由。

QQ 能选到新图，提示不同应用可能使用不同查询或刷新策略。没有跟踪 QQ 的具体查询，因此不能据此断言它直接扫文件，也不能断言同一时刻系统库已经完成了提交。

## 2. 从截图写入到系统正式发布

测试由系统截图按键事件触发，媒体服务记录的调用者是 `com.oplus.screenshot`。下表使用同一张截图的服务日志、文件采样和窗口焦点记录。时间已换算成相对值，避免公开私人图片路径和操作记录。

| 相对插入时间 | 证据 | 能证明什么 |
| --- | --- | --- |
| 0 ms | MediaProvider 插入 `.pending-…png` | 截图组件已申请媒体记录 |
| +104 ms | `LongshotCapture` 窗口获得焦点 | 截图交互界面处于前台 |
| 约 +182 ms | 临时文件的最后修改时间，采样大小 257,272 字节 | 文件已有数据，后续正式文件大小相同 |
| +5,267 ms | MediaProvider 记录临时路径更新为正式路径 | 截图组件完成这一轮发布时的路径更新 |
| +5,286 ms | 原窗口重新获得焦点 | 界面退出时间与正式发布很接近 |

该次测试脚本没有确认照片选择器首屏成功出现，不能拿它计算首屏显示时间。插入和正式路径更新来自两条带毫秒时间戳的服务日志，分别为 `14:12:03.269`、`14:12:08.536`。其他两次控制测试的差为 5.264 秒和 5.232 秒。同一天另八次截图的间隔约为 0.544–1.281 秒，延迟会变化。

### 保存代码与推断边界

- `com.oplus.screenshot.save.executor.c` 构造包含 `is_pending=1` 的记录，插入后打开输出流写入图片。代码里另有写入校验和 `storeImmediately` 分支。
- `com.oplus.screenshot.save.worker.a` 设置大小、`is_pending=0`、清除到期时间，执行 `ContentResolver.update` 并发出变更通知。正式记录的事后查询也显示 `is_pending=0`。
- 写入中的记录一般不会作为可供其他应用选择的普通媒体出现。即便字节数稳定，仍应等待生产者完成提交。参见 [MediaStore.MediaColumns.IS_PENDING](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns#IS_PENDING)。

窗口退场与提交时间接近，值得继续测试预览交互。没有证据证明截图组件写死了五秒休眠，也不能把这五秒计入选择器的缓存延迟。强制清除 pending 有暴露未写完文件的风险，因此本模块不改截图流程。

### 普通图片的对照

用 root 把一张测试 PNG 复制到共享图片目录后，磁盘上立即有文件。约 162 秒后按文件名查询 `external.db` 仍没有对应记录。这项对照说明“文件存在”不足以证明“已登记到媒体库”。root 复制与普通应用调用 MediaStore 保存走的路径可能不同，无法用它证明每个应用都漏发了扫描通知。实验也没有独立证实打开相册一定触发了扫描。

## 3. 关联 MediaStore、相册与 Picker 三份记录

用只读方式对照以下三个表。研究使用带 WAL 可见性的 SQLite 只读连接，针对已知测试图片查行。没有直接编辑任何数据库。

| 位置 | 有用字段 | 可回答的问题 |
| --- | --- | --- |
| MediaProvider 的 `external.db → files` | `_id`、`is_pending`、`is_trashed`、`media_type` | 图片是否已登记，是否仍在提交中 |
| ColorOS 相册的 `gallery.db → local_media` | `media_id`、`generation_modified`、`invalid`、`is_trashed` | 相册本地索引是否已有这条记录 |
| MediaProvider 的 `picker.db → media` | `local_id`、`sync_generation`、`is_visible` | 选择器是否已同步这条记录并允许显示 |

对本机的本地媒体，可以用 `files._id = local_media.media_id = media.local_id` 关联，最后一个字段按文本匹配。不能用三张表各自的 `_id` 直接连接。下面的参数 `:id` 指同一张已知媒体的 MediaStore ID，每条查询分别在对应数据库执行。

```sql
SELECT _id, is_pending, is_trashed, media_type FROM files WHERE _id = :id;
SELECT media_id, generation_modified, invalid, is_trashed FROM local_media WHERE media_id = :id;
SELECT local_id, sync_generation, is_visible FROM media WHERE local_id = CAST(:id AS TEXT);
```

一个较快的样本中，截图在 12:39:32.368 插入，12:39:33.066 提交，12:39:37 出现 DocumentsUI，12:39:39 进入厂商相册选图页。相册与 Picker 事后读到相同的代次值，按毫秒时间戳解释对应约 12:39:42.193。代次值可能因更新而变化，**不能当作首次插入、首次同步或首屏出现时间**。这个样本提供了调查同步层的线索，无法单独证明界面卡了九秒。

删除一张测试图后，磁盘文件已消失，系统库和 Picker 仍一度保留记录。让系统只核对那一个已删除的路径后，这两处记录消失，相册独立索引在最后一次核对时仍留有该行。这说明三处状态可能不同步。删除事件与新增事件的处理方式有差别。

## 4. 确认 Android 照片选择器实际使用的本地源

在系统服务转储中同时看 Picker 的数据库与同步控制器。以下是节选。

```text
isCloudMediaInPhotoPickerEnabled=false
Picker db facade state:
  mLocalProvider=com.coloros.gallery3d.photopicker
  mCloudProvider=null
Picker sync controller state:
  mLocalProvider=com.coloros.gallery3d.photopicker
```

包管理器将 `com.coloros.gallery3d.photopicker` 映射到 `com.oplus.gallery.openabilitypage.photopicker.GalleryCloudMediaProvider`。一次拉起 Photo Picker 的记录中，系统确实以 `com.android.providers.media.module` 为调用方启动了这个相册 Provider。类名虽然含有 Cloud，系统依然把它用作**本地源**。

从两个 APK 的 DEX 静态分析可以复原以下查询过程。

1. 相册的 `GalleryCloudMediaProvider.onCreate` 建立 `GalleryProviderSource`。`onGetMediaCollectionInfo` 取得媒体集合 ID 和最近同步代次，涉及 `max(generation_modified)` 和删除记录的代次。
2. `onQueryMedia` 委托给 `GalleryProviderSource`。本机代码查询 `local_media`，根据代次、回收站状态、有效性等条件过滤。相册索引尚未包含的图，走这条查询也得不到。
3. `PickerDataLayer` 在本机关闭云媒体的配置下有查询前同步的分支。`PickerSyncManager.syncMediaImmediately` 可调度 `ImmediateSyncWorker`，等待上限为 10 秒。该上限不等于每次都等 10 秒。即便即时同步成功，也只能同步当前数据源已经返回的记录。
4. `PickerDbFacade.createVisibleMediaQueryBuilder` 加入 `is_visible = 1` 条件。Picker 的可见性字段与保存端的 `IS_PENDING` 含义不同，不能互相代替。数据库中已经可见也不代表屏幕已经重绘。

相册 `PickerDataSyncHelper` 还有直接通知、约 500 ms 延后通知、按 3,000 ms 间隔限制通知频率等分支。限频分支在距离上次通知不足 3 秒时只补足剩余时间。没有逐次捕获实际命中的分支，不能把这几个数字相加计算用户的等待时间。

**当前解释**　有的照片还未发布，有的已发布但相册或选图页还没更新。打开相册可能促使索引刷新，也可能只是让保存流程有时间完成。两种情况都会产生“打开相册就好了”的体验。问题早于用户后来安装的文件隐藏模块，调查没有把它作为成因，也没有通过停用它来做对照。

## 5. 模块选择系统已有的原生分支

本机 MediaProvider 的 `getAvailableAndInit` 在初始化时调用 `OplusPhotoPickerUtil.getAvailableGalleryData`。它向相册发送 `isGalleryDataValid`，读取 `gallery_data_is_available` 和 `gallery_picker_provider_version`。相册的可用性判断包含检查 `gallery.db` 是否存在，没有逐张确认刚保存的图片已入库。

`initPhotoPickerData` 按结果设置本地 authority，交给 `PickerSyncController` 和 `PickerDbFacade`。查询链可以简化为下图。

```text
Android Photo Picker
  └─ MediaProvider / PickerDataLayer
       └─ PickerSyncController 选择本地源
            ├─ 可用   → com.coloros.gallery3d.photopicker → 相册 local_media
            └─ 不可用 → com.android.providers.media.photopicker → 系统本地媒体
```

媒体新增、更新回调中也有检查相册可用性的分支。因此只改一条数据库记录并不能完整切换数据源。NativePicker 在相册进程中改写一次查询的返回值，让系统自己处理后续选择。具体实现见 [PickerHook.java](../src/dev/nativepicker/coloros/PickerHook.java)。

| 判断位置 | 模块行为 |
| --- | --- |
| 加载包 | 只处理 `com.coloros.gallery3d`，同时写入 LSPosed 推荐作用域 |
| 目标方法 | `GalleryCloudMediaProvider.call(String authority, String method, String arg, Bundle extras)` 的返回回调 |
| 匹配条件 | authority 为 `com.coloros.gallery3d.photopicker` 且 method 为 `isGalleryDataValid` |
| 返回内容 | 原返回是 Bundle 且可用标志为真时复制 Bundle，只改该标志为假。保留版本号和其他字段 |
| 其他情况 | 原方法抛错、其他方法或 authority、空结果、缺字段、原值已为假时不修改 |

系统还有重新探测相册和处理 `gallery_allow_access_media` 的路径。模块没有拦截后者。即使启动时切换成功，之后仍可能切回相册。查看实际 `mLocalProvider` 能区分这类情况与回调从未执行。

v1.0.0 不改变相册 `SelectionActivity` 的刷新流程，不提前提交截图，不全盘扫描。不经过 Android Photo Picker 的页面可能完全没有变化。

## 6. 验证数据源与用户体验

### 可复现的对照方法

1. **基线**　停用模块并重启。记下系统、相册和 LSPosed 版本。打开平时出问题的选图页，记录真实组件和本地源。
2. **区分入口**　分别从原应用和标准 `PICK_IMAGES` 入口测试。下面前两条只读，最后一条会打开系统选择器，适合手动测试时使用。

```sh
adb shell 'dumpsys activity activities | grep -E "mResumedActivity|mFocusedApp"'
adb shell 'dumpsys activity provider media | grep -F "mLocalProvider="'
adb shell am start -W -a android.provider.action.PICK_IMAGES -t 'image/*'
```

3. **区分保存端**　分别用相同应用正常保存普通图片、用系统截图。每轮用不同测试图片。记录保存时间、MediaStore 发布时刻、打开选择器的时刻和首次看到新图的时刻。区分停留在页面时自动更新与关闭重开后才出现。
4. **等时对照**　先做不打开相册直接等待的一组。再做等待相同时间、期间打开相册的一组。只有第二组稳定更快才支持“打开相册能额外触发刷新”的推断。
5. **启用模块**　只勾选系统相册，先重启相册，再重启系统媒体选择器。重复同一流程，核对 LSPosed 日志和两处本地源。打开一次相册后再查一次，排除中途切回。多测几轮并保留所有样本。
6. **判定**　仅当系统改走原生源，且相同选图入口从媒体发布到首次可见的间隔缩短，才算该场景得到改善。顺便检查选择后能否正常打开图片、相册分组和排序是否可用。

### 验证记录

| 已有证据 | 仍需验证 |
| --- | --- |
| v1.0.0 只重启相册后，两处本地源仍指向厂商相册。再重启系统媒体选择器后，两处均改为原生源 | 固件更新和长时间使用后能否保持切换结果 |
| 用户反馈常用应用选图更快，但单独打开相册仍可能迟迟看不到新图 | 两个页面各自的首屏改善幅度，以及切换是否改变了相册同步时机 |
| v1.2.0 的模拟回调、分页和恢复测试通过 | 真机后台调度、冻结恢复及相册界面实际刷新时间 |

复现时只需提供与测试图片有关的脱敏数据。请勿上传完整的相册数据库、系统转储、设备标识或含私人内容的截图。

## 7. 选择器已能选到，相册仍然缺图

原生选图绕开了相册索引，但不会替相册把新图写进 `local_media`。判断相册是否漏收，要用已发布的 MediaStore 图片逐一核对相册记录。单看 `mLocalProvider` 无法判断相册同步进度。现有对照也不足以证明切换本地源导致相册变慢。

在 v1.1.0 测试版的实机日志中，一次检查了 32 张图，发现 9 张缺失并提交了这 9 张。随后一轮检查 32 张，缺失数为 0。事后只读核对相册库，原先缺失的 9 张截图都已有有效记录。这一结果支持按 ID 请求相册补收，但最近 24 小时的检查范围会遗漏更早的记录。

### v1.2.0 的补查范围

1. [RecentImages](../src/dev/nativepicker/coloros/RecentImages.java) 查询主存储 `external_primary` 已发布的图片。每批按 `date_added` 回看最近 30 × 24 小时，计算依据是加入媒体库的时间，与拍摄时间无关。只处理非回收站、大小和宽高有效的记录。
2. 按媒体 ID 和路径查询相册的 `local_media`。任意一项匹配就跳过，即使该条记录在相册里不可见，也不强行重建。对于缺失的图片，再排除 `picker_deleted_media` 中的删除记录。
3. 按 ID 再查一次系统媒体库，检查文件路径、大小、存在状态和上级目录中的 `.nomedia`。遇到隐藏路径或受保护目录就跳过。路径变化、文件暂不可读或大小不符时暂缓提交。
4. [GalleryRepair](../src/dev/nativepicker/coloros/GalleryRepair.java) 通过相册的 `tu5.f()` 取得 `IMediaDBSyncDM`，调用 `j(long[])` 传入待补收的媒体 ID。相册负责入库。该接口依赖厂商版本，所以补查仅在 17.31.17（170310170）且已有读图权限时运行。

### 进度、调度和复核

同一次写入可能给多张图分配相同的 `generation_modified`。如果每页只记最后一个代次，下页直接查更大的代次，就会跨过同批的其余图片。模块先固定本次查询的代次区间，区间内按 `_id DESC` 排序，下一页只取小于上页末尾 ID 的记录。开发期用实机媒体库做只读分页对照，419 条符合条件的记录分成 14 批，没有重复或漏项。

[RepairQueue](../src/dev/nativepicker/coloros/RepairQueue.java) 在新变更、到期复核和未完页之间轮换。每批最多 32 条，完成后等待约 2 秒。主进程初始化约 1.5 秒后开始，进入主页可提前唤醒，密集的图片变更通知会合并。离开主页不会取消任务。没有待办时停止查询，系统冻结或结束相册进程时也无法继续执行。

[RepairProgress](../src/dev/nativepicker/coloros/RepairProgress.java) 在提交请求前把代次、未完成的页和待复核 ID 一起写入相册私有非备份目录下的 `dev.nativepicker.coloros-v3.bin`。查询失败时保留原断点。进程重新启动会继续未完成的工作。媒体库版本变化、检测到相册数据库被替换、代次回退或断点损坏时重新建立进度，仍受 30 天限制。

请求提交后，首次复核约等 6 秒。如果仍未查到相册记录，后续间隔逐步延长至 30 秒、2 分钟、10 分钟、1 小时、6 小时，之后维持 6 小时。再次核对时已入库的记录会移出队列，超过 30 天的也会移除。相册界面本身的过滤和缩略图刷新仍由厂商控制。

在 JVM 模拟测试中，只触发相册进程创建回调，没有触发主页回调，调度器就连续完成了 32、32、8 条三批。真机验证时，可在首次补查期间切到别的应用，观察 LSPosed 日志里的 `[NativePicker] repair history` 是否继续出现。若有 `submitted`，再看后续的 `confirmed` 和相册界面，分别确认补收请求、索引更新和图片显示。
