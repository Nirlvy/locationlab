# 定点 · LocationLab

定点是 Android 固定位置测试工具。当前源码构建的 APK 要求 **Android 9 及以上，且系统支持 ARM64（`arm64-v8a`）**。安装一个 APK 即可使用地图选点、多源搜索、收藏和内置定位诊断。

**仅支持 32 位应用的设备**请保留或下载 [已发布的 0.3.7（26）](https://github.com/Nirlvy/locationlab/releases/tag/v0.3.7)。该发布页中的 APK 同时包含 ARM32 和 ARM64 地图库。此后从源码或 Actions 构建的 APK 只包含 ARM64 地图库。

[下载最新正式版](https://github.com/Nirlvy/locationlab/releases/latest) · [查看发布记录](https://github.com/Nirlvy/locationlab/releases) · [构建与发布](https://github.com/Nirlvy/locationlab/actions/workflows/publish-locationlab.yml)

下载 `LocationLab-版本号.apk`。初次打开使用无 Root 模式，Debug 默认关闭。

**从 0.3.6 升级**可以直接覆盖安装，收藏和首页选点保留。0.3.7 只提供「无 Root」和「仅 Root 模块」。此前使用「Root 兼容」的用户升级后默认选中无 Root，点开始定位才会运行。旧的限时模拟、示例点和后台验证已移除。

### 从 0.3.5 或更早版本迁移

0.3.6 改用包名 `com.nirlvy.locationlab` 和定点专用签名。旧版 `dev.nirlvy.locationlab` 可和新版并存，不能直接覆盖。旧版的收藏、最近选择、服务密钥和授权不会自动迁移。

1. 在旧版先停止模拟，记录需要保留的收藏名称、经纬度及坐标系。保留旧版直到核对完数据。
2. 安装新版，切到与旧版相同的坐标系，点首页「编辑」输入坐标并重新收藏。按需在「管理密钥」重新填写服务密钥。
3. 给新版授权，使用系统模拟时在开发者选项重新选择定点。使用 Root 模块时重新启用新版并设置作用域、重启。确认新版正常后再卸载旧版和旧接收端。

## 选点和收藏

1. 首页默认使用 **GCJ-02，经度在前，纬度在后**。可以拖动地图、点地图选点，或点“编辑”输入坐标。点蓝色坐标行可切换为百度 BD-09 经纬度或 GPS 原始 WGS84 坐标，应用会记住选择。
2. 想保存手机所在的位置，点 **收藏夹 → 收藏当前位置**。允许精确位置并打开系统定位，获取新位置后填写名称并保存。此操作保持地图选点不变。正在使用无 Root 时，请先点“停止”，等清理完成再获取当前位置。
3. 想保存选中的位置，点地图下方的“☆ 收藏”，也可以点搜索结果右侧的星号。点“已收藏”或收藏夹里的“编辑”可改名、移除。收藏夹可按名称和地址筛选，清空最近选择不影响收藏。
4. 选点和开始输出是两个步骤。运行时选了新位置，需点“更新定位”才会切换。点“停止”结束会话。

### 坐标和搜索

高德和腾讯地图常用 GCJ-02。百度定位 SDK 默认输出 GCJ-02，百度地图 SDK 默认使用 BD09LL，经纬度要按来源选择。[百度地图定位说明](https://lbsyun.baidu.com/docs/android/androidsdk/guide/create-map/location)

定点在输入、展示和标注解析时做近似转换。地图、历史、收藏和 Android 系统定位接口内部沿用 WGS84，升级后原有地点保留原坐标。转换使用粗略的经纬度范围判断，中国大陆以外或边界附近请核对坐标来源并优先使用 WGS84。[高德坐标说明](https://lbs.amap.com/faq/advisory/others/39838)

| 搜索框示例 | 如何解析 |
| --- | --- |
| `121.491478, 31.235023` | 使用首页选中的坐标系，支持中英文逗号或空格 |
| `高德 121.491478 31.235023` | 指定 GCJ-02，也接受“腾讯”和“GCJ-02” |
| `百度 121.498082, 31.240699` | 指定百度经纬度，也接受“BD-09”“BD09LL”。不支持百度墨卡托米制坐标 |
| `WGS84 121.487000, 31.237000` | 指定 WGS84，也接受“GPS” |
| `geo:31.237000,121.487000?z=15` | 按 Android 链接规范使用纬度、经度，按 WGS84 处理 |
| `https://uri.amap.com/marker?position=121.491478,31.235023` | 在本机读取高德标注坐标 |

百度标注链接也可直接粘贴，例如 `https://api.map.baidu.com/marker?location=31.240699,121.498082&title=外滩`。链接的 `location` 按纬度、经度读取，默认 BD09LL，也识别明确指定的 `coord_type=gcj02` 或 `coord_type=wgs84`。[百度标注协议](https://lbsyun.baidu.com/docs/webapi/mapadjustment/uri/web)

以上格式在本机解析。旧式数字输入在第二项绝对值大于 90、第一项不超过 90 时会识别为纬度在前，并标明顺序。两个数都不超过 90 时，请明确按经度在前输入。[Android 地图链接格式](https://developer.android.com/guide/components/intents-common#Maps) · [高德标注链接](https://lbs.amap.com/api/uri-api/guide/mobile-web/point/)

### 搜更多地点

**免 Key 查门店、园区和学校**。在首页点“搜索目的地”，先试“上海市普陀区环球港”这样的完整地址。也可以点“全国”选城市，再搜店名。城市提示只在当前搜索页生效。输入时只匹配本机收藏，点“搜索”才提交关键词。

**搜索固定为多源。** 定点同时查询系统地址服务、Photon 和城镇地名。点“管理密钥”填入高德、百度或腾讯的 Web 服务密钥后，每次搜索也会自动查询相应服务。结果分批显示，相邻的同名地点会合并。某个来源超时，其他结果仍可选。升级后保留原有密钥、收藏和历史，原来的单一来源选择会清除。

**已经有地点链接时**，可以在高德的地点详情页分享给定点，或复制链接后点“粘贴导入”。定点首页已打开时也可以继续接收分享。点“解析”核对结果，再点整行选中，或点星号收藏。

高德单地点分享支持带坐标的 `wb.amap.com` 链接。对于 `surl.amap.com` 短链，点击“解析”会向高德查询一次，尝试从返回的跳转地址中读取坐标，不访问跳转目标。只含地点编号的链接、整条路线、地点合集可能无法导入。百度短链可改用上表里的百度经纬度或带坐标的标注链接。分享、粘贴和解析都不会自动选点或启动模拟。

| 来源 | 返回数量 | 使用条件 |
| --- | --- | --- |
| 系统地址服务 | 最多 5 条 | 手机提供的 [Geocoder](https://developer.android.com/reference/android/location/Geocoder)，可能返回其他城市的地点 |
| Photon | 最多 20 条 | 使用 OpenStreetMap 数据。优先查原文，识别到城市时会在匹配不足时拆分地名补搜，最多提交 3 个不同查询。[Photon 接口](https://github.com/komoot/photon/blob/master/docs/api-v1.md) |
| 城镇地名 | 最多 20 条 | 适合搜国内乡镇和村庄，数据来自 [Open-Meteo / GeoNames](https://open-meteo.com/en/docs/geocoding-api)，署名许可 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)。[免费接口限非商业使用](https://open-meteo.com/en/terms) |
| 高德 POI | 最多 25 条 | 高德 Web 服务 Key，开通[高德 POI 搜索](https://lbs.amap.com/api/webservice/guide/api-advanced/newpoisearch) |
| 百度 POI | 最多 20 条 | 百度地图服务端 AK，开通[百度地点检索](https://lbsyun.baidu.com/docs/webapi/placev3/guide/webservice-placeapiV3/interfaceDocumentV2) |
| 腾讯地点 | 最多 20 条主结果，另可附带子地点 | 腾讯位置服务 WebService Key，开通[腾讯地点提示](https://lbs.qq.com/service/webService/webServiceGuide/webServiceSuggestion) |

在“管理密钥”中可以分别填写、替换或清除三家地图的密钥。请按服务商的使用条款、访问控制和配额要求配置。应用只支持直接使用密钥的查询。若服务要求固定出口 IP 或额外的服务端签名，请使用其他来源。

## 选择定位模式

**不想在开发者选项里选择模拟位置应用**，请在 LSPosed / Vector 中启用定点、勾选「系统框架」并重启手机。然后在定点首页选择「仅 Root 模块」，检查系统框架连接状态。已开启系统框架的用户升级后也要重启一次，才能加载新模块。

| 模式 | 系统模拟授权 | 定位方式 |
| --- | --- | --- |
| 无 Root | 需要 | 定点每秒向可用的系统通道写入两次位置 |
| 仅 Root 模块 | 无需 | 兼容的系统模块每秒为有效的定位请求提供一次带模拟标记的测试位置 |

「仅 Root 模块」需要当前版本的可用模块。定点检查系统框架的实时连接和定位接口，不会主动申请超级用户权限。未接通时该选项置灰。启动时再次核对，运行中超过 4 秒没有收到有效报告就会停止本次 Root 会话。无 Root 模式不依赖模块。

如果仅使用应用内适配，需让框架在定点自身和目标应用中都加载模块，重开这两个应用并保持目标应用运行。此时仅覆盖已连接的应用。若需要全局的系统定位，请优先使用系统框架。

**核对 QQ** 时，先启动定位，在聊天的「发送位置」预览点右下角准星，等待几秒再看选中地点。只需预览，无需发送。0.3.5 曾在一台 Android 17 手机的 QQ 9.1.31 上验证纯 Root 刷新，未单独勾选 QQ。[查看实测范围和结果](docs/review-0.3.5.md)

### 仅 Root 的定位更新

在支持的 Android 12 及以上系统上，首页显示「支持定时更新」。启动后，模块每秒为已有的 GPS、网络和系统融合定位请求提供一次测试位置。系统继续核对应用的定位授权、精度、请求间隔、最小移动距离和有效期。模块排除系统定位服务、跨用户请求、紧急定位和绕过常规限制的请求。测试位置只用于接收方，不写入系统定位源的缓存。定点无需持续申请真实 GPS 数据。[Android 定位请求](https://developer.android.com/reference/android/location/LocationRequest) · [模拟标记](https://developer.android.com/reference/android/location/Location#setMock(boolean))

开启 Debug 后显示的「已受理」表示系统准备投递的回调次数。纯 Root 会排除定点自身，内置诊断与定点共用应用身份。请到目标应用检查实际收到的位置。

设备缺少定时更新接口或只有应用模块接入时，定点会在模块连接后主动请求系统定位。此时模块只能处理来源已有的数据，室内或信号差时可能长时间没有更新。主程序按来源统计新数据，重复时间戳和超过 3.5 秒的旧数据不计数。停止或模块断开后取消请求。[Android 定位更新接口](https://developer.android.com/reference/android/location/LocationManager#requestLocationUpdates(java.lang.String,long,float,android.location.LocationListener,android.os.Looper))

### 设置系统模拟

打开系统定位并允许定点使用精确位置。在开发者选项里搜索“模拟位置”或“模拟位置信息应用”，选择定点。首页的“检查权限与运行状态”会显示还缺什么。点“开始定位”可打开缺少的权限或设置，返回后再点一次开始。

### 华为提示「正在使用模拟位置 · 定位功能不可用」

在 HarmonyOS 2.0 真机上复现时，这条通知来自华为定位服务。通知出现期间，GPS、网络和融合定位仍能读到测试位置。停止模拟后，提示随之消失。定点保留系统提示和模拟标记。

开始模拟后，点首页 **核对模拟位置**，查看已启用通道最近一次读到的位置是否与本次应用的目标一致。点「刷新」重新读取。此功能按需执行，不保存回读历史。若显示过期或未读到，请先核对系统定位、精确位置和模拟位置授权。也请回到目标地图点「我的位置」，确认地图最终采用的结果。

### 开发者选项没有模拟位置入口

点 **检查权限与运行状态 → 找不到模拟位置入口？查看 ADB 方法**。应用会根据自己所在的 Android 用户生成授权、查询、撤销命令。使用自己的测试设备和可信电脑，开启 USB 调试并在手机上确认连接。厂商或单位策略可能限制 ADB 授权。

在装有 [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools) 的电脑上，可以复制页面里的命令执行，也可在 PowerShell 7 中使用随附脚本。源码目录下的用法如下。

```powershell
# 默认只查询
./scripts/mock-location.ps1

# 显式授权并回读状态。返回定点检查结果，再手动开始
./scripts/mock-location.ps1 -Action Allow

# 先在定点中点停止，确认系统和 Google 通道已清理，再撤销
./scripts/mock-location.ps1 -Action Revoke
```

授权和撤销只涉及 `com.nirlvy.locationlab` 的模拟位置权限。默认使用当前 Android 用户。多台设备用 `-Serial` 选择，工作资料等其他用户用 `-UserId` 指定。找不到 adb 时可用 `-AdbPath` 指定文件。加 `-WhatIf` 可预览操作。脚本不启动定位、修改其他应用或调整电池策略。用完后可以关闭 USB 调试。

### 检查地图在后台和熄屏时是否停更

1. 首页选好目标点，点「开始定位」。用无 Root 模式时，可点「核对模拟位置」查看系统最近一次读数。
2. 直接打开高德、百度或腾讯地图，点地图自己的「我的位置」。比对蓝点、路名和周围地标，然后切到桌面、返回地图，重新定位。需要验证熄屏时，再熄屏一段时间并唤醒，重复核对。
3. 使用完回定点点「停止」，也可以点通知中的停止按钮。普通定位需要手动结束。系统读数与地图结果分开看，地图可能自行采用 Wi-Fi、基站或缓存。[高德定位参数](https://lbs.amap.com/api/android-location-sdk/guide/android-location/getlocation/)


**熄屏时保持定位更新** 默认开启。两种模式运行期间，定点在设备处于非交互状态时申请有超时的 CPU 唤醒锁，亮屏或停止时释放。它可能增加耗电，不能保证跨过所有系统节电限制。可在停止后关闭此开关。若定点发生停更，请检查它的后台耗电设置。应用不自动更改这些设置。[Android 唤醒锁](https://developer.android.com/develop/background-work/background-tasks/awake/wakelock/best-practices)

### 从系统日志核对停更时间

手机已连接 ADB 时，停止模拟后尽快运行下方命令。它只读取系统事件，适合区分“应用取消订阅”和“系统冻结应用”。

```powershell
./scripts/mock-location.ps1 -Action Timeline

# 需要核对每次系统送达时，增加参数
./scripts/mock-location.ps1 -Action Timeline -IncludeDeliveries
```

此脚本仅适用于无 Root 模式。它用设备上最近一次 GPS 模拟的开始和结束时间划定区间。输出只包含测试区间起止时间、系统屏幕开关记录，以及指定用户下定点、旧版接收端、高德地图、百度地图、腾讯地图、QQ 的订阅、前后台和冻结事件。加上 `-IncludeDeliveries` 会列出系统留存的“位置送达”记录。一个应用可以同时有多个监听，同一时刻可能出现多条记录。即使系统送达，应用最终显示的位置仍需在界面上核对。不会保存原始日志或显示坐标。时间按手机本地时钟显示。系统的 GPS 模拟记录通常无法说明是哪款应用开启的，请对照自己的测试时间。

出现“取消订阅”时，对应的系统监听已移除，应用仍可能用其他通道。只有系统提供冻结记录时才会显示“冻结”和“解冻中”。如果电量历史没有提供可对照的屏幕时间，脚本仍会列出定位事件。如果记录已过期、系统格式不支持或测试还没结束，可能只有区间边界或无法识别区间。缺少事件时不能断定应用在持续取位。

### 定位通道和诊断

- 定点分别尝试 GPS、网络和系统融合测试提供者，同一轮使用相同时间戳，每 5 秒检查自身通道是否被停用。Google Play 服务可用时自动尝试 Google 融合定位。单个来源被拒绝时，检查页会提示，其他可用来源可继续输出。系统保留模拟标记。[Android 测试提供者](https://developer.android.com/reference/android/location/LocationManager#addTestProvider(java.lang.String,%20android.location.provider.ProviderProperties,%20java.util.Set%3Cjava.lang.String%3E)) · [Google 融合定位](https://developers.google.com/android/reference/com/google/android/gms/location/FusedLocationProviderClient)
- 开启 **设置 → Debug**，打开「内置诊断与运行日志」，允许精确位置，点“读取定位”。它分别统计 GPS、网络、系统融合、被动定位和 Google FLP。被动定位只接收其他来源产生的更新。普通“读取定位”离开界面后会取消订阅。
- 内置诊断的普通读取用原始坐标比较。样本需来自本次应用目标之后，且数据年龄不超过 5 秒。距离不超过 1 米时显示“坐标一致”。这里衡量的是接口返回值与测试点的差距，手机实际定位精度另看日志。
- 主程序在后台停更时，先检查手机对定点的后台耗电限制。曾在一加上观察到前台服务仍然存在、坐标时间戳却停止变化。新版记录本次最长更新间隔，超过 3.5 秒会提示。若清理提示仍存在，先恢复模拟位置授权，再点“停止”。
- 第三方应用可能使用自己的网络定位、缓存或拒绝模拟位置。内置诊断只能证明定点收到的回调。核对第三方应用时应观察其主动取位结果。

## Root 模式需要逐个勾选应用吗

使用「仅 Root 模块」时，在兼容的 LSPosed / Vector 环境中勾选**系统框架**并重启手机。打开定点，点“查看作用范围”。系统模块已连接、相应接口已接入时，同一 Android 用户下使用这些系统接口的普通应用通常无需逐个勾选。

需要应用进程内的适配时，例如项目已有的高德 SDK 回调适配，还要把对应应用加入模块作用域，再彻底重开该应用。定点不自动修改框架作用域。只有 Root 权限、模块未连接或接口未接入时，无法据此确认定位生效。详情见 [LSPosed 模块作用域](https://github.com/LSPosed/LSPosed/wiki/Module-Scope)。

**核对指定应用**时，先开启 Debug 并启动定位，再进入目标应用请求位置，回到定点打开「检查权限与运行状态 → 定位通道与模块诊断」。可按包名查看模块版本和最近的报告，例如 QQ 主应用为 `com.tencent.mobileqq`。只有系统框架接入时，应用可以使用系统通道而不出现在列表。勾选作用域、模块报告取位和预览选中目标地点要分别核对。

## 数据处理

- 收藏、最近选择、上次选点和偏好保存在本机。加载 OpenFreeMap 底图会请求浏览区域。提交搜索时，关键词和指定的城市会发给本次参与搜索的服务。请求不会自动附加手机当前位置。
- 高德、百度、腾讯的密钥分别使用 Android Keystore 管理的密钥加密保存在本机。查询时仅发给对应服务商。请用受限密钥，避免在源码、日志或截图中附上密钥。
- 粘贴导入只在点击时读取剪贴板文字。解析高德短链仅向高德提交短链中的标识。
- 启用模块期间，同一用户的普通应用可通过会话接口读取所选测试点。详细诊断仅在开启 Debug 时允许定点自身读取。应用模块连接列表只在本次会话的内存中保留。停止会话会清空列表，接口不再返回上次测试坐标。进程重启不会自动恢复输出。
- 在设置中关闭 Debug 会立即隐藏诊断入口并清除本地诊断汇总。普通定位不会因此停止。手动导出只写入选定文件，内容为版本、模式和汇总数据。已导出的文件由用户自行保管。

## 开发验收台账

### 未发布 · 2026-12-26

以下改动基于 [0.3.7 的发布提交](https://github.com/Nirlvy/locationlab/commit/924a38b289747910e0fcee150783c2b9092d1fcf)，尚未包含在 0.3.7 发布页的 APK 中。包名、签名配置和最低 Android 版本保持不变。

**架构变更**。移除 `armeabi-v7a`，Debug 和 Release 只打包 `arm64-v8a`。签名前检查 ARM64 地图库、ELF 架构和 16 KB 对齐。用同一套应用代码对比，未签名 Release 从 32.27 MB 减至 22.66 MB，原 ARM64 地图库内容不变。

| 优先级 | 复现条件和原表现 | 修复后的验收结果 |
| --- | --- | --- |
| 高 | 停止时恰好撤销模拟位置授权，系统静默忽略移除操作。模拟驱动中仍有 3 个通道，清理记录只剩 2 个 | 移除后复查授权。恢复授权并重建会话后可清理全部通道，未授权时不能启动 |
| 高 | 粘贴带排版负号或不换行空格的经纬度会进入联网搜索分支。缺值或重复的 `geo:` 参数可能误选占位点或第一个点 | 识别这些负号和空格。分号分隔的数字、缺值或重复的 `q` 在本机报错。名称里的 `%26` 和 `%2B` 分别显示为 `&` 和 `+` |
| 中 | Android 9、10 先返回 31 秒前的旧位置，随后才有新读数，原订阅已提前结束 | 旧版连续订阅在原有 20 秒内继续等待，接受有效读数后释放。取消或超时后不再回调，明确标记为模拟的读数不能存为当前位置 |
| 中 | 旋转屏幕后，收藏名称草稿丢失，移除确认框可能留在旧页面，分批返回的搜索结果被误标为已完成 | 在内存中保留名称和光标，旋转时取消未确认的移除操作。保留已返回的地点并提示搜索暂停，用户重新点击才发起请求 |
| 中 | 640 × 320 dp 横屏预留 24 dp 顶部空间后，结果区高度为零 | 可用高度不足时，筛选栏随结果滚动，收藏按钮可以完整显示 |
| 低 | 包名迁移后，搜索和分享请求仍报告旧包名 | 请求头随当前构建的包名和版本更新 |

**本地验证**通过 88 项常规单元测试、43 项 Robolectric 用例、27 项模拟授权与事件脚本检查、4 项发布元数据测试和 5 项 APK 架构测试。Robolectric 覆盖 Android 9、10、15，含一次联网样例，验证环球港、嘉兴乌镇和高德公开短链。Debug 和未签名 Release 构建通过，APK 文件与原生库对齐检查通过，旧双架构包被新校验拦截。主程序 Lint 有 4 条已有警告，涉及旧系统常量、Gradle 版本和界面文字，三个模块均无错误。

**真机验证待完成**。在测试机上打开系统定位并允许精确位置，先不在开发者选项里选择定点。点击开始应引导到设置，授权返回后应等用户手动启动。撤权再停止，恢复授权后确认可以清理。停止后在收藏夹获取当前位置，旋转屏幕再取消保存，核对地图选点和最近选择保持不变。本轮未测试需密钥的在线服务和第三方应用。

## 从源码构建

Windows 下使用 PowerShell 7、JDK 17、Android SDK Platform 37 和 Build Tools 36.0.0。配置 `JAVA_HOME` 和 `ANDROID_HOME`，或在工作区的 `local.properties` 指定 `sdk.dir`。首次下载 Gradle 和依赖需要网络。发布元数据测试另需 Python 3。

```powershell
# 无需本地签名材料即可检查单元测试、未签名 Release 和 Lint
./build.ps1 -Tasks @('-PunsignedRelease=true', ':core:test', ':app:testDebugUnitTest', ':app:assembleRelease', ':app:lintRelease', ':probe:lintRelease', ':access:lintRelease')
./scripts/tests/mock-location.test.ps1
python -B -m unittest scripts.tests.test_release_metadata scripts.tests.test_verify_apk
python -B scripts/verify_apk.py app/build/outputs/apk/release/app-release-unsigned.apk

# 可选的搜索、收藏和定位授权测试，首次运行需下载 Robolectric 依赖
$uiTests = @('-PunsignedRelease=true', '-I', 'scripts/tests/search-ui.gradle', ':app:testDebugUnitTest', '--tests', '*SearchScreenTest', '--tests', '*LocationAccessTest')
./build.ps1 -Tasks $uiTests

# 可选的公开地标联网样例，默认跳过，不需要地图密钥
./build.ps1 -Tasks ($uiTests + '-PpublicSearchSample=true')

# 如需自行签名，首次使用且不存在本地签名时执行一次
./scripts/init-signing.ps1

# 已有本地签名配置时，运行调试构建、单元测试和 Lint
./build.ps1

# 使用本地证书构建
./build.ps1 -Tasks @(':core:test', ':app:testDebugUnitTest', ':app:assembleRelease', ':app:lintRelease', ':probe:lintRelease', ':access:lintRelease')
```

正式 APK 位于 `app/build/outputs/apk/release/`。自行生成的证书与官方证书不同，无法覆盖官方安装。正式包关闭系统调试，设置中的 Debug 只控制应用内诊断。

## 用 GitHub Actions 发布

测试阶段先在本地打包，正式发版时再推送到 `main`。每次推送都会自动打包、签名。将本版更新说明写入 `docs/releases/版本号.md`，工作流会把正文加入对应发布页。到 [定点 · 构建与发布](https://github.com/Nirlvy/locationlab/actions/workflows/publish-locationlab.yml) 打开对应提交，在 **Artifacts** 中下载 `LocationLab-版本号-signed`，解压后即可安装。压缩包包含签名 APK 和 SHA-256 校验文件，保留 30 天。`unsigned` 是签名前的临时文件，无法直接安装。

当主程序的版本号首次发布时，工作流自动创建同名版本标签和 [GitHub Release](https://github.com/Nirlvy/locationlab/releases)。同版本后续提交会生成新的构建产物，保留原 Release。要发布下一版，在 `app/build.gradle` 里更新 `versionName` 和 `versionCode` 后推送即可。Release 仅附签名 APK，校验值在发布说明中。

也可手动运行工作流或推送 `v主版本.次版本.修订号` 格式的标签。已有标签必须与主程序版本和待发布提交匹配。

### 维护签名

在仓库的 **Settings → Environments → release-signing** 中，仅允许 `main` 分支和 `v*.*.*` 标签使用该环境。配置以下两个 Actions 环境密钥。

| 名称 | 内容 |
| --- | --- |
| `LOCATIONLAB_RELEASE_PKCS12` | 定点专用 PKCS12 签名库的 Base64，密钥别名为 `nirlvy` |
| `LOCATIONLAB_RELEASE_PASSWORD` | 密钥库和别名共用的密码 |

私钥文件和密码只保存在本机及受限的环境密钥中。工作流的 `EXPECTED_CERT` 为 0.3.6 起定点专用证书的 SHA-256 指纹。签名变更会影响覆盖安装。自行维护的分支需要使用自己的证书并相应更新指纹。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| `app/` | 地图、搜索、收藏、定位会话和 Root 模块 |
| `core/` | 坐标、权限、会话有效期和单元测试 |
| `access/` | 两个应用共用的权限流程、定位来源和界面组件 |
| `probe/` | 内置前台定位诊断与回调日志 |
| `scripts/` | 签名初始化、模拟位置授权和事件查询、APK 检查和脚本测试 |
| `.github/workflows/` | 推送到 `main` 时自动打包、签名，首次发布新版本时创建 Release |

[0.3.7 无 Root 三款地图实测](docs/releases/0.3.7.md) · [0.3.5 纯 Root 与 QQ 预览实测](docs/review-0.3.5.md) · [0.3.3 多源搜索与定位实测](docs/review-0.3.3.md) · [0.3.2 地点搜索验证](docs/search-0.3.2.md) · [0.3.1 后台和熄屏实测](docs/review-0.3.1.md) · [0.3.0 项目审阅与真机验证](docs/review-0.3.0.md) · [地图数据署名](https://www.openstreetmap.org/copyright) · [FakeLoc 许可声明](app/src/main/assets/licenses/FakeLoc-MIT.txt)

地图数据来自 OpenStreetMap / OpenMapTiles。搜索的省市区名称取自 [Administrative-divisions-of-China](https://github.com/modood/Administrative-divisions-of-China)，[许可声明](app/src/main/assets/licenses/city-names.txt)随安装包保留。Root 适配设计参考 FakeLoc，相关 MIT 声明随源码和 APK 保留。
