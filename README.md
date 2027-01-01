# 栖点 · Locus

栖点是 Android 固定位置测试工具。当前源码构建的 APK 要求 **Android 9 及以上，且系统支持 ARM64（`arm64-v8a`）**。安装一个 APK 即可使用地图选点、多源搜索、收藏和内置定位诊断。

**仅支持 32 位应用的设备**请保留或下载 [已发布的 0.3.7（26）](https://github.com/Nirlvy/locationlab/releases/tag/v0.3.7)（同时包含 ARM32 与 ARM64 地图库）。此后从源码或 Actions 构建的 APK 只包含 ARM64 地图库。

[下载最新正式版](https://github.com/Nirlvy/locationlab/releases/latest) · [查看发布记录](https://github.com/Nirlvy/locationlab/releases) · [构建与发布](https://github.com/Nirlvy/locationlab/actions/workflows/publish-locationlab.yml)

## 安装与迁移

栖点的包名是 `com.nirlvy.locus`，候选 APK 文件名为 `Locus-版本号.apk`。初次打开使用无 Root 模式，Debug 默认关闭。当前源码改动尚未发布，既有 0.3.8 Release 仍是原包名的 APK。详见[开发验收台账](#开发验收台账)。

从 `com.nirlvy.locationlab`（0.3.6–0.3.8）或 `dev.nirlvy.locationlab`（0.3.5 及更早）迁移时，先停止旧版定位并等清理完成，再独立安装栖点。两代应用可并存，收藏、选点、设置与 Android Keystore 中的密钥均留在旧应用。可以在旧版记录或逐项复制收藏坐标，新版选点后重新收藏，并在密钥管理中重新填写服务 Key。为栖点重新授予精确位置和通知权限，按所选模式重新指定模拟位置应用，或重新启用 LSPosed 模块、配置作用域和重启。参与 Root 限定范围测试的自有接收端也需更新清单中的握手 action。

## 选点和收藏

1. 首页默认使用 **GCJ-02，经度在前，纬度在后**。可拖动/点击地图选点，或点“编辑”输入坐标；点蓝色坐标行切换百度 BD-09 或 GPS 原始 WGS84。
2. 点 **收藏夹 → 收藏当前位置** 保存手机当前真实位置（保持地图选点不变）。正在运行无 Root 时，先停止并完成清理再获取。
3. 点地图下方“☆ 收藏”或搜索结果星号保存地点；清空最近选择不影响收藏。
4. 选点和开始输出相互独立；运行时换点需点“更新定位”，点“停止”结束会话。

### 坐标和搜索

高德和腾讯地图常用 GCJ-02；百度定位 SDK 默认 GCJ-02，百度地图 SDK 默认 BD09LL。[百度地图定位说明](https://lbsyun.baidu.com/docs/android/androidsdk/guide/create-map/location) · [高德坐标说明](https://lbs.amap.com/faq/advisory/others/39838)。栖点在输入、展示和标注解析时做近似转换，内部沿用 WGS84；中国大陆以外或边界附近请优先使用 WGS84。

| 搜索框示例 | 如何解析 |
| --- | --- |
| `121.491478, 31.235023` | 使用首页选中的坐标系，支持中英文逗号或空格 |
| `高德 121.491478 31.235023` | 指定 GCJ-02，也接受“腾讯”和“GCJ-02” |
| `百度 121.498082, 31.240699` | 指定百度经纬度（BD-09 / BD09LL），不支持百度墨卡托米制坐标 |
| `WGS84 121.487000, 31.237000` | 指定 WGS84，也接受“GPS” |
| `geo:31.237000,121.487000?z=15` | 按 Android 链接规范使用纬度、经度（WGS84） |
| `https://uri.amap.com/marker?position=121.491478,31.235023` | 在本机读取高德标注坐标 |

也支持百度标注链接（如 `https://api.map.baidu.com/marker?location=31.240699,121.498082&title=外滩`，`location` 按纬度、经度读取，默认 BD09LL，支持 `coord_type=gcj02` / `wgs84`）。[Android 地图链接格式](https://developer.android.com/guide/components/intents-common#Maps) · [高德标注链接](https://lbs.amap.com/api/uri-api/guide/mobile-web/point/) · [百度标注协议](https://lbsyun.baidu.com/docs/webapi/mapadjustment/uri/web)

### 搜更多地点

**免 Key 多源搜索**。首页点“搜索目的地”，输入完整地址或先选城市再搜店名；输入时仅匹配本机收藏，点“搜索”才提交查询。默认同时查询系统地址服务（最多 5 条，[Geocoder](https://developer.android.com/reference/android/location/Geocoder)）、Photon（最多 20 条，[OpenStreetMap](https://github.com/komoot/photon/blob/master/docs/api-v1.md)）和城镇地名（最多 20 条，[Open-Meteo / GeoNames](https://open-meteo.com/en/docs/geocoding-api)，[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)，[非商业条款](https://open-meteo.com/en/terms)）；在“管理密钥”配置高德（最多 25 条）、百度（最多 20 条）或腾讯（最多 20 条主结果）Web 服务 Key 后同步查询。结果分批显示并合并相邻同名地点。

支持从高德地点详情页分享给栖点，或复制链接后点“粘贴导入”（支持带坐标的 `wb.amap.com` 与单次 302 解析的 `surl.amap.com` 短链）。分享、粘贴和解析均需用户手动确认选点，不会自动启动模拟。

## 选择定位模式

**不想在开发者选项里选择模拟位置应用**，在 LSPosed / Vector 中启用栖点、勾选「系统框架」并重启，再在首页选择「仅 Root 模块」。系统模块或主程序升级后需重启以加载新版。

| 模式 | 系统模拟授权 | 定位方式 |
| --- | --- | --- |
| 无 Root | 需要 | 栖点按约 500 ms（±60 ms 抖动）向可用系统测试通道写入位置 |
| 仅 Root 模块 | 无需 | 兼容的系统模块按约 1 秒周期处理有效定位请求，实际送达取决于系统与请求条件 |

「仅 Root 模块」需要开启系统定位、授予栖点精确位置权限并保持前台服务运行；栖点不申请超级用户权限。系统接口不兼容、缺少兼容检查或运行中报告异常时，首页显示原因，需用户手动切换无 Root 或修复后重启。

### 仅 Root 的定位更新与测试范围

Android 12（API 31）是系统定时接口的代码最低候选版本；AOSP 参考实现自 Android 15（API 35）起提供 `mEmergencyHelper` 紧急定位保护检查，实际可用性取决于设备的系统实现。Android 9～11 可继续使用无 Root 模式。系统路径保留定位权限、精度及请求条件，排除跨用户、紧急定位及系统定位服务；原始新建位置不强制打标，已有副本保留原始标记状态。系统定位源缓存与接收端读数分开核对。[Android 定位请求](https://developer.android.com/reference/android/location/LocationRequest) · [模拟标记](https://developer.android.com/reference/android/location/Location)

首页区分「定时接口已连接」「等待当前点受理」「系统已受理，接收端待核对」。请用独立授权的自有接收端分别核对缓存、回调、生成时间与模拟标记；内置诊断与栖点共用应用身份，不能代替独立验证。停止时会话接口立即停止返回坐标，若模块已取过本轮点，倒计时（约 3.5 秒有效期）结束前禁止重开、换模式或改测试范围。

**限定 Root 测试范围**。默认不额外限定系统测试通道的接收范围；可在停止后通过「设置 → Root 测试范围」限定到单个主动声明参与的同用户可调试应用（[接收端清单示例](scripts/tests/hms/README.md)），运行中发现模块断开、应用卸载、身份变化或权限失效会立即停止。未限定范围时，直接读取会话坐标要求接收端同签名、独立 UID、主动声明参与、可调试且具备精确位置权限；普通应用无法读取坐标。限定范围后关闭所有应用直接读取坐标。

「设置」中的**基站与 NMEA 隔离**和**Wi-Fi 扫描隔离**默认关闭，停止会话后可分别修改。在 LSPosed 中勾选高德或钉钉后，前者只限制基站和原始 GNSS 接口，后者置空 Wi-Fi 扫描结果并隐藏当前连接的 BSSID/SSID。开启 Wi-Fi 隔离可能影响依赖 Wi-Fi 扫描或连接信息的功能。

### 设置系统模拟与清理

开启系统定位与精确位置权限，在开发者选项中选择栖点为模拟位置应用。开始模拟后点 **核对模拟位置** 可查看已接入通道与一致读数，支持「刷新」和「重试」暂时失败的通道。点「停止」后栖点立即取消待写入位置并顺序清理系统测试通道与 Google FLP；清理完成前主按钮显示「等待清理」，撤权或失败时请先恢复授权/服务再点「停止」。Google FLP 等待满 15 秒未确认时会提示「尚未确认」，不重复发起请求。

HarmonyOS 2.0 历史真机实测中，华为定位服务会提示「正在使用模拟位置 · 定位功能不可用」，该历史测试下 GPS、网络与融合定位仍可读到测试位置，停止后提示消失。

**找不到模拟位置入口**时，在「检查权限与运行状态」查看 ADB 命令，或用 PowerShell 7 运行：

```powershell
./scripts/mock-location.ps1                   # 默认仅查询
./scripts/mock-location.ps1 -Action Allow     # 授权并回读状态
./scripts/mock-location.ps1 -Action Revoke    # 在栖点停止并清理后再撤销
./scripts/mock-location.ps1 -Action Timeline  # 无 Root 停止后查系统订阅/前后台/冻结时间线（可加 -IncludeDeliveries）
```

仅操作 `com.nirlvy.locus` 的模拟位置权限（支持 `-Serial`、`-UserId`、`-AdbPath`、`-WhatIf`），不保存原始日志或坐标。

### 后台、通道与内置诊断

- **熄屏时保持定位更新** 默认开启，非交互状态申请有超时的 CPU 唤醒锁，亮屏或停止时释放；如仍停更请检查系统后台耗电限制，新版记录最长更新间隔并在超过 3.5 秒时提示。[Android 唤醒锁](https://developer.android.com/develop/background-work/background-tasks/awake/wakelock/best-practices)
- 栖点提供静止测试点，每轮重新采样抖动元数据（精度 4–7 m、速度 0–0.03 m/s、方位 0–3°、海拔 24–36 m、GPS 卫星 7–11 颗、cn0 30–40），不生成 GNSS 状态或 NMEA 观测数据。
- 栖点依次尝试 GPS、网络、系统融合测试提供者（API 30+ 尽量镜像真实提供者属性，读不到时回落合成属性，每 5 秒检查停用状态）与 Google FLP。Android 测试提供者产生的原始位置由平台标记为模拟位置，接收端结果需独立核对。[Android 测试提供者](https://developer.android.com/reference/android/location/LocationManager#addTestProvider(java.lang.String,%20android.location.provider.ProviderProperties,%20java.util.Set%3Cjava.lang.String%3E)) · [Google 融合定位](https://developers.google.com/android/reference/com/google/android/gms/location/FusedLocationProviderClient)
- 开启 **设置 → Debug** 可进入「内置诊断与运行日志」，按来源统计回调并分开展示坐标、时效（3.5 秒内且不早于当前点生效、误差 1 米以内）与模拟标记；首页「核对模拟位置」同时要求带 Android 模拟标记。

## 数据处理

- 收藏、最近选择、上次选点、Root 测试范围和偏好仅存本机；地图密钥经 Android Keystore 加密保存，仅发给对应服务商。
- 加载底图请求浏览区域；搜索仅在点击后提交关键词与城市，不附带当前位置；粘贴导入仅在点击时读剪贴板；高德短链仅向高德请求标识。
- 运行中坐标仅存内存，停止即清空，升级后清理旧会话与 SDK 坐标残留，进程重启不自动恢复输出。关闭 Debug 立即隐藏诊断并清除本地诊断汇总。

## 开发验收台账

### 未发布（基于 0.3.8 / 27，含 [089f6dd](https://github.com/Nirlvy/locationlab/commit/089f6dd) 及本轮修订）

| 范围 | 当前实现与修复 | 验证状态 |
| --- | --- | --- |
| 无 Root 主程序与帧采样 | `MockFix.fill` 移除强制 `setMock(true)`（保留原始标记与已有 GPS extras），新增每轮重采样 `Sample`（精度 4–7 m、速度 0–0.03、方位 0–3°、海拔 24–36 m、卫星 7–11、cn0 30–40）；`LocationSessionService` 的 500 ms tick 加入 ±60 ms 抖动，`PlatformDriver.add` 在 API 30+ 镜像真实 `ProviderProperties` 并回落合成值；`GoogleMockController` 保留未过期帧时间戳并在延迟启用超过 1 秒时刷新；首页 `PositionCheck` 调用 `DeliveryCheck.classify()`（同时校验时效、距离与模拟标记），内置诊断使用 `compareFix()` 分开展示，收藏当前位置保留模拟标记过滤 | 单元与 Robolectric 通过，待真机验证 |
| 停止、换点与清理 | 首页停止立即取消待写入位置（消除 Android 9/15 延迟 1.65 秒停止时的 6 次系统写入与 4 次 Google 写入）；按样本生成时间筛选，旧停止/换点指令不影响后续会话；Google FLP 等待 15 秒提示「尚未确认」，清理顺序不变；停止后 Root 保持 3.5 秒到期倒计时 | Android 9/10/15 Robolectric 通过，待真机验证 |
| Root 兼容检查与系统侧剥标 | 缺少兼容检查、紧急定位保护不可确认（AOSP 自 API 35 起具备 `mEmergencyHelper`）或运行故障时拒绝返回测试点并在服务检查中止，Debug 开启时保留最近一次 `system_error` 不被后续心跳覆盖。`SessionProvider` 在无 Root 活跃会话仅向 `SYSTEM_UID` 上报 `mock_mask`、租约心跳与当前目标坐标；`SystemLocationHook` 在 `acceptLocationChange` 对外部副本剥标、在 `getLastLocation` 对外部副本 fill 目标坐标并剥标（仍经 `getPermittedLocation` 保持粗/精权限精度，栖点自身与系统/定位源/紧急/绕过 UID 豁免）；`SettingsProviderHook`（含 `SettingsMask`）在会话活跃期间于系统进程内通过 `call` 与 `query`（含 URI 路径与 `selection` 两种形式）屏蔽外部同用户读取 `mock_location`、`development_settings_enabled`、`adb_enabled`；系统模块线程改名 `location-sys-sync` | 单元与 Android 9/12–15 模拟环境通过；系统框架真机未测 |
| 会话握手、应用侧 Hook 与来源隔离 | 普通应用携带 `SIGNAL_TOKEN` 且符合范围时，收到 `mock_mask`、活跃心跳及独立的 `source_isolation`、`wifi_isolation`，信号分支不返回 `lat`、`lon` 或 `owner_uid`。3.5 秒租约覆盖模拟标记与来源隔离，基站和原始 GNSS 回调沿用基站/NMEA 开关，Wi-Fi 扫描、BSSID、SSID 使用新开关。两项默认关闭，支持无 Root 与 Root 会话，并按高德、钉钉白名单生效 | 见本轮本地验证。目标应用真机待测 |
| 高德 SDK 公开可信度接口 | 掩码活跃且定位成功时，`AMapLocation.getTrustedLevel()` 使用公开 `TRUSTED_LEVEL_HIGH`（缺失时使用 `1`），允许 WGS84、GCJ02 或空坐标系。错误与未知坐标系保留 SDK 原结果。已通过坐标系校验的副本经可用的公开 `setTrustedLevel(int)` 更新。合成地址仅在 Debug 开启时写入 | 见本轮本地验证。SDK 真机待测 |
| 品牌、包名与图标 | 应用改名栖点 · Locus，包名改为 `com.nirlvy.locus`，使用三层矢量自适应图标并动态生成 Root 测试接收端 action。迁移须独立安装与重新授权。本轮版本为 `0.3.8`（27） | 见本轮 APK 检查 |
| 搜索、构建与 CI | 修复 `PlaceSearchClient` 在 OkHttp 15 秒 `callTimeout` 内部取消时丢失回调导致搜索卡住的问题；`PlaceSearchActivity` 缓存收藏快照。GitHub Actions 验证三模块 `lintRelease`、Python 单测、授权脚本与 7 组 Robolectric 回归，并按 Locus 命名 APK 与签名产物 | 见本轮本地验证。CI 推送后核验 |

**纯无 Root 残余面（真机验证前记录，应用内无法消除）**：
- **平台已确认**：Android 平台模拟标记（缓存 `getLastKnownLocation`、单次 `getCurrentLocation` 与连续回调送达）、Google FLP 模拟标记、传感器与 GNSS 状态 / NMEA 无伪造、`mock_location` 系统设置（API 23 已弃用，但部分应用仍读取）、`development_settings_enabled` / `adb_enabled` 开发者设置。
- **设备 / 待核实项**：`getTestProviderEntries` 测试提供者包名暴露（非 Android 公开 API，具体系统版本与访问条件待核实）、`isProviderEnabled` 状态差异、模拟器/虚拟化运行环境识别、高德装包黑名单（当前 SDK 版本实际检测行为待真机核对）。
- **已加载系统模块 / 应用侧 hook 时的残余面**：`isProviderEnabled` 状态、传感器/NMEA 无伪造、LSPosed 作用域卫生（仅勾选系统框架与必要目标应用）、`XposedBridge` 日志标签；客户端 `NameValueCache` 在会话前已缓存的设置值不保证立即失效。

**本轮本地验证**。在 Windows PowerShell 7 下，114 项常规单测（`:core:test` 50 项、`:app:testDebugUnitTest` 64 项）、7 组 Robolectric 回归（149 项通过，跳过 1 项可选联网地标样例）、27 项离线授权与事件脚本检查及 13 项 Python 单测通过。`:app`、`:probe`、`:access` 的 Release Lint 均为 0 错误，主程序有 `AndroidGradlePluginVersion` 和 `ChromeOsAbiSupport` 两条既有警告。

**本轮 APK 检查**。未签名 Release APK 为 21,445,667 字节（20.45 MiB），比改动前的本地未签名包少 250,924 字节（约 1.16%）。`aapt2 dump badging` 核对了包名 `com.nirlvy.locus`、名称「栖点」、`0.3.8` / `27`、不可调试和仅 `arm64-v8a`。`zipalign -c -P 16 -v 4` 和 `verify_apk.py` 均通过，分别验证 APK 中原生库的页对齐和 ELF 加载段对齐。

**待真机核对**。核对纯无 Root 的启动、停止清理、Google FLP 与华为/厂商提示。核对无 Root 配合系统框架时的外部接收端回调、缓存、设置读数，以及栖点「核对模拟位置」和「收藏当前位置」的自身标记识别。使用 Root 模块时核对会话启停、换点后的首条读数、两项隔离分别开启时的基站/NMEA 与 Wi-Fi 行为，以及高德 SDK 的公开可信度返回。另核对大字体设置页和桌面自适应图标。

### 已发布版本记录

- **0.3.8（27） · 2026-12-27**：详见 [0.3.8 更新与验收说明](docs/releases/0.3.8.md)。
- 更早版本实测记录留存于 `docs/`（见文末链接）。

## 从源码构建

Windows 下使用 PowerShell 7、JDK 17、Android SDK Platform 37 和 Build Tools 36.0.0（配置 `JAVA_HOME`/`ANDROID_HOME` 或 `local.properties`）。发布元数据测试另需 Python 3。

```powershell
# 单元测试、未签名 Release 和 Lint（无需本地签名）
./build.ps1 -Tasks @('-PunsignedRelease=true', ':core:test', ':app:testDebugUnitTest', ':app:assembleRelease', ':app:lintRelease', ':probe:lintRelease', ':access:lintRelease')
./scripts/tests/mock-location.test.ps1
python -B -m unittest scripts.tests.test_release_metadata scripts.tests.test_verify_apk scripts.tests.test_compare_location
python -B scripts/verify_apk.py app/build/outputs/apk/release/app-release-unsigned.apk

# 搜索、收藏、会话和定位授权 Robolectric 回归测试（首次运行需下载依赖）
$uiTests = @('-PunsignedRelease=true', '-I', 'scripts/tests/search-ui.gradle', ':app:testDebugUnitTest')
foreach ($name in 'SearchScreenTest','LocationAccessTest','GoogleCleanupTest','ProviderRecoveryTest','RootTestScopeTest','SessionHomeTest','SessionStatusTest') {
    $uiTests += @('--tests', "*$name")
}
./build.ps1 -Tasks $uiTests

# 可选联网公开地标样例 / 本地签名初始化 / 本地完整构建
./build.ps1 -Tasks ($uiTests + '-PpublicSearchSample=true')
./scripts/init-signing.ps1
./build.ps1
```

厂商 SDK 对照可使用 [华为 HMS 对照页](scripts/tests/hms/README.md)（不进入正式 APK）与离线汇总脚本 `python -X utf8 -B scripts/tests/compare_location.py --help`。

## 用 GitHub Actions 发布

推送至 `main` 或 `v主.次.修订` 标签会自动构建、签名并上传 30 天有效的 `Locus-版本号-signed` 产物；版本号首次发布时自动创建 Release 并附加 `docs/releases/版本号.md`。仓库 `release-signing` 环境（仅限 `main` 与 `v*.*.*`）需配置 `LOCATIONLAB_RELEASE_PKCS12`（别名 `nirlvy`）与 `LOCATIONLAB_RELEASE_PASSWORD`，工作流核对 0.3.6 起专用证书指纹 `EXPECTED_CERT`。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `app/` | 地图、搜索、收藏、定位会话和 Root 模块 |
| `core/` | 坐标、权限、会话信号/有效期和单元测试 |
| `access/` | 主程序与内置诊断共用的权限流程、定位来源和界面组件 |
| `probe/` | 内置前台定位诊断与回调日志 |
| `scripts/` | 签名初始化、模拟位置授权和事件查询、APK 检查和脚本测试 |
| `.github/workflows/` | 自动打包、签名与首次发布 Release |

[0.3.8 更新与验收](docs/releases/0.3.8.md) · [0.3.7 无 Root 三款地图实测](docs/releases/0.3.7.md) · [0.3.5 纯 Root 与 QQ 预览实测](docs/review-0.3.5.md) · [0.3.3 多源搜索与定位实测](docs/review-0.3.3.md) · [0.3.2 地点搜索验证](docs/search-0.3.2.md) · [0.3.1 后台和熄屏实测](docs/review-0.3.1.md) · [0.3.0 项目审阅与真机验证](docs/review-0.3.0.md) · [地图数据署名](https://www.openstreetmap.org/copyright) · [FakeLoc 许可声明](app/src/main/assets/licenses/FakeLoc-MIT.txt)

地图数据来自 OpenStreetMap / OpenMapTiles；省市区名称取自 [Administrative-divisions-of-China](https://github.com/modood/Administrative-divisions-of-China)（[许可](app/src/main/assets/licenses/city-names.txt)）；Root 适配设计参考 FakeLoc（MIT）。
