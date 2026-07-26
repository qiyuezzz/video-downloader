# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 全局语言规则

本仓库的所有回复、说明文档、代码注释、Git 提交信息及 PR 内容一律使用中文；技术标识符、命令、API 名称可保留英文。提交信息采用中文 Conventional Commit 风格（如 `feat: 支持新站点解析`、`fix: 修复重复下载检测`）。

## 常用命令

Windows 用 `.\gradlew.bat`，macOS/Linux 用 `./gradlew`：

```bash
.\gradlew.bat assembleDebug        # 调试 APK，输出 app/build/outputs/apk/debug/app-debug.apk
.\gradlew.bat test                 # 全部 JVM 单元测试
.\gradlew.bat testDebugUnitTest --tests "com.example.videodownload.util.UrlNormalizerTest"  # 单个测试类
.\gradlew.bat lint                 # Android Lint；abortOnError=true，新增告警必须处理
.\gradlew.bat assembleRelease      # 发布 APK（minify+shrinkResources）
.\gradlew.bat connectedAndroidTest # 设备测试，需连接设备或模拟器
```

发布：推送 `v*` Tag 触发 `.github/workflows/release.yml` 自动构建、签名并创建 GitHub Release（changelog 按 Conventional Commit 类型分组，版本号从 `app/build.gradle.kts` 的 `versionName` 提取）。Release 签名需 `RELEASE_STORE_FILE`/`RELEASE_STORE_PASSWORD`/`RELEASE_KEY_ALIAS`/`RELEASE_KEY_PASSWORD` 四个 Gradle 属性齐全，缺一则不创建 signingConfig。

## 项目概况

单模块 Android 应用（`:app`）：视频解析、下载与本地管理。Kotlin / Jetpack Compose / Material3，minSdk 29、compileSdk/targetSdk 36、Java 11，Release 仅打包 `arm64-v8a`（debug 额外包含 `x86_64`，否则 x86_64 模拟器上 yt-dlp 子进程会因 ARM 转译报 CANNOT LINK EXECUTABLE），界面语言 zh/en。依赖版本统一维护在 `gradle/libs.versions.toml`，Compose 由 BOM 管理版本，不要单独指定；仓库地址集中在 `settings.gradle.kts`（`FAIL_ON_PROJECT_REPOS`，含 Aliyun 镜像），不要在模块内加 repository。

## 核心架构

业务代码在 `app/src/main/java/com/example/videodownload/`，三条主线：

### 1. 解析链路（parser/）

「专用解析器优先，yt-dlp 兼容回退」。`ParseCoordinator` 定义在 `parser/VideoParser.kt` 中（没有独立文件），按顺序对 `supports(url)` 匹配的专用解析器（`TwitterApiParser`、`BilibiliNativeParser`、`InstagramAnonymousParser`）调用 `parse()`，返回非空 `formats` 即采用；全部失败则回退 `YtDlpParser`。各解析器 `supports()` 域互斥，顺序不影响正常结果。

- 新增站点：实现 `VideoParser` 接口，在 `HomeViewModel` 构造 `ParseCoordinator` 处注册。
- `YtDlpEngine`（单例）统一管理 yt-dlp 初始化：`MainApplication.onCreate` 在 IO 协程中预热，失败时清理 `noBackupFilesDir` 下引擎目录后重试一次，避免解压中断留下坏状态。

### 2. 下载链路（downloader/ + HomeViewModel）

`HomeViewModel` 是全局中枢：持有解析状态、下载任务列表与历史记录，经 WorkManager 入队 `VideoDownloadWorker`，并逐任务观察 `WorkInfo` 进度。`VideoDownloadWorker` 是 `CoroutineWorker`，以 `dataSync` 前台服务运行并展示进度通知，按格式分流两个下载引擎（均返回 `Flow<DownloadState>`）：直链文件走 `VideoDownloader`（OkHttp + SAF 流式写入，支持 HTTP Range 断点续传）；`ext == "m3u8"` 的任务走 `YtDlpDownloader`（yt-dlp 按 formatId 下载到 `noBackupFilesDir/ytdlp-downloads/<taskId>` 私有临时目录，完成后流式复制进 SAF，`--continue` + `--keep-fragments` 复用分片实现续传——缺少后者时 yt-dlp 中断即擦除分片，续传会退化为重新下载；删除任务时需清理临时目录）。SAF 目录解析/文件名清洗在 `SafDownloadTarget` 中共用。应用重启后 `restoreActiveDownloads()` 从 DataStore 恢复未完成任务为 `Interrupted` 状态。下载状态变更应补充 `app/src/test/` 单元测试。

### 3. 持久化（data/）

没有 Room。全部持久化走 Preferences DataStore（`SettingsDataStore`）：设置项为普通键值；下载历史与活跃任务是 JSON 字符串，由 `DownloadRecordCodec`（org.json）编解码并集中处理旧数据兼容默认值。

### UI 与导航

**Configuration 快照陷阱**：`MainActivity.attachBaseContext` 用 `createConfigurationContext` 包装 Context（注入语言与主题），该 Context 的 `Configuration` 是固定快照，**不随系统配置变化刷新**。因此 `LocalConfiguration`、`isSystemInDarkTheme()` 读到的 uiMode/orientation 都可能是过期值——深色模式改用 `MainActivity.systemDarkTheme` 可观测状态驱动，播放器横竖屏改用本地状态（初值取自 `Resources.getSystem()`）。新增依赖屏幕配置的逻辑前务必注意这一点。

单 Activity + Compose。`navigation/AppNavigation.kt` 未使用 NavHost，而是手动状态切换：`selectedRoute` + `rememberSaveableStateHolder` 管理三个底部 Tab（首页/视频/设置），播放器与下载任务页是通过本地 state 叠加的全屏覆盖层。`HomeViewModel` 与 `AppUpdateViewModel` 在 `AppNavigation` 层创建并向下传递；无 DI 框架，依赖在 ViewModel 内手动构造。

## 关键约束（改动前必读）

- **网络**：复用 `util/NetworkClients.standard` 或 `.noRedirect`，不要在解析器里新建 OkHttpClient；统一请求头（移动端/桌面端 UA、B 站 Referer 等）在 `util/NetworkConstants`。
- **存储**：只用 SAF / `DocumentFile`（用户经系统目录选择器授权），**不要**申请 `READ/WRITE_EXTERNAL_STORAGE` 类权限。
- **Manifest**：`usesCleartextTraffic=false`、`allowBackup=false`，新增网络请求前确认是否需要调整。
- **打包**：`jniLibs.useLegacyPackaging=true` 是 yt-dlp 从 `nativeLibraryDir` 解压 Python/FFmpeg 所必需，不要关闭。
- **ProGuard**：Release 移除所有 `android.util.Log` 调用——不要依赖日志排查发布版问题，测试不要断言日志；含反射的新依赖需在 `app/proguard-rules.pro` 补 keep 规则。
- **文档同步**：`README.md`（中）与 `README_EN.md`（英）内容保持一致，改一端同步另一端。
- **敏感信息**：签名文件、密码、Cookie、账号数据不入库；应用不内置登录或 Cookie 管理，受登录/地区/年龄限制的内容解析失败属预期。

## 测试与风格

JUnit 4，JVM 测试在 `app/src/test/`（命名 `<Subject>Test.kt`），已覆盖 parser、util、downloader、data；依赖设备、SAF 授权或真实界面的行为放 `app/src/androidTest/`。解析器、URL 规范化与下载状态变更优先补单元测试，修缺陷时附回归测试。

Kotlin 官方风格、4 空格缩进。私有 `MutableStateFlow` 以 `_` 前缀命名，只公开只读 `StateFlow`；异步进 `viewModelScope`，阻塞 I/O 用 `Dispatchers.IO`。

更多细节（CI Secrets 配置、PR 要求等）见 `AGENTS.md`。
