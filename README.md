# 定点 · LocationLab

定点是 Android 固定位置测试工具。当前源码构建的 APK 要求 **Android 9 及以上，且系统支持 ARM64（`arm64-v8a`）**。安装一个 APK 即可使用地图选点、多源搜索、收藏和内置定位诊断。

**仅支持 32 位应用的设备**请保留或下载 [已发布的 0.3.7（26）](https://github.com/Nirlvy/locationlab/releases/tag/v0.3.7)。该发布页中的 APK 同时包含 ARM32 和 ARM64 地图库。此后从源码或 Actions 构建的 APK 只包含 ARM64 地图库。

[下载最新正式版](https://github.com/Nirlvy/locationlab/releases/latest) · [查看发布记录](https://github.com/Nirlvy/locationlab/releases) · [构建与发布](https://github.com/Nirlvy/locationlab/actions/workflows/publish-locationlab.yml)

下载 `LocationLab-版本号.apk`。初次打开使用无 Root 模式，Debug 默认关闭。

本分支的去标记、样本抖动、系统侧剥标与设置屏蔽及 Root 兼容检查等改动尚未发布。最新开发验证见[开发验收台账](#开发验收台账)。

**从官方 0.3.6 或 0.3.7 升级到 0.3.8** 时，请先停止定位。支持 ARM64 的设备可以直接覆盖安装，保留收藏、首页选点和设置。使用系统模块的设备升级后请重启。新版保留「无 Root」和「仅 Root 模块」。此前选择「Root 兼容」的用户升级后默认使用无 Root，点击开始定位才会运行。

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
| 无 Root | 需要 | 定点按约 500 ms（±60 ms 抖动）向可用的系统通道写入位置 |
| 仅 Root 模块 | 无需 | 兼容的系统模块每秒为有效的定位请求提供一次保留原始标记状态的测试位置 |

「仅 Root 模块」需要开启系统定位、授予定点精确位置权限，并保持前台定位服务运行。定点不会主动申请超级用户权限。选择模式、启动和运行期间都会核对模块状态。系统接口不兼容时，首页显示原因，用户可自行切换到无 Root 模式。定点不会自动切换或启动新会话。

系统模块和主程序升级后请先重启。旧模块缺少兼容检查、无法核实紧急定位保护或报告接口异常时，定点停止向该接口提供测试点。超过 4 秒没有新报告，原有连接状态失效。限定测试范围时，服务在下次检查发现系统模块断开就会停止会话。

[0.3.5 在一台 Android 17 设备上做过纯 Root 测试](docs/review-0.3.5.md)。这份历史记录只覆盖当时的设备和软件版本。

### 仅 Root 的定位更新

Android 12 是系统定时接口的最低候选版本。实际可用性取决于设备的系统实现和安全检查。Android 9～11 仍可使用正常授权的无 Root 模式。系统路径保留模拟标记、定位权限、精度及请求条件，排除跨用户、紧急定位及系统定位服务。系统定位源缓存与接收端读数分开核对。[Android 定位请求](https://developer.android.com/reference/android/location/LocationRequest) · [模拟标记](https://developer.android.com/reference/android/location/Location)

首页会区分「定时接口已连接」「等待当前点受理」「系统已受理，接收端待核对」。系统受理只表示系统侧处理了请求。请用独立授权的自有接收端核对位置、生成时间和模拟标记。内置诊断与定点共用应用身份，不能代替独立验证。

关闭 Debug 时，首页只使用当前会话已有的受理状态，不保存受理统计。确认换点后重新等待，旧点或旧会话的回报不会把新点显示为已受理。开启 Debug 后可查看当前点和整次会话的计数。

已有可用接口但不支持定时更新时，定点会主动请求系统定位。换点后按样本生成时间重新统计，换点前或时间相同、重复、过期的样本不计入新点。信号差时可能长时间没有新数据。停止或模块断开后取消请求。

停止时，会话接口立即停止返回坐标。若模块已取过本轮测试点，首页会显示旧读数有效期的剩余秒数。控制器在到期前暂停开始、换模式和修改测试范围。重复停止不会延长等待。上次进程意外结束时，重新打开最多再等一个有效期（约 3.5 秒）。倒计时只反映定点的有效期，其他应用已收到的缓存可能保留更久。

### 限定 Root 测试范围

在「设置 → Root 测试范围」中，可将一次 Root 测试限定到一个自有调试应用。运行期间范围锁定，停止并等倒计时结束后可以更改。这个选择不改变无 Root 的系统模拟范围。

1. 接收端使用独立 UID，在调试版本的已导出主页声明参与测试，并授予精确位置权限。[接收端清单示例](scripts/tests/hms/README.md)。声明只用于发现自愿参与的调试应用，使用普通 Android 定位接口时无需接入 HMS。
2. 在定点中核对包名并确认。定点只查询声明参与的应用。只有系统模块在线时才可开始限定测试，接收端仍受系统定位权限和原有请求条件约束。
3. 运行中定点会复查参与资格。系统模块断开或发现应用被卸载、身份变化、权限失效时会停止。失效选择会保留，需主动重新选择或恢复原有范围。

### 设置系统模拟

打开系统定位并允许定点使用精确位置。在开发者选项里搜索“模拟位置”或“模拟位置信息应用”，选择定点。首页的“检查权限与运行状态”会显示还缺什么。点“开始定位”可打开缺少的权限或设置，返回后再点一次开始。

### 华为提示「正在使用模拟位置 · 定位功能不可用」

在 HarmonyOS 2.0 真机上复现时，这条通知来自华为定位服务。通知出现期间，GPS、网络和融合定位仍能读到测试位置。停止模拟后，提示随之消失。定点保留系统提示和模拟标记。

开始模拟后，点首页 **核对模拟位置**。页面分别列出已接入的通道数和一致的读数。例如「2 / 3 个通道已接入，2 个读数一致」表示仍有一路未接入。设备未提供的融合定位会单列。点「刷新」只查读数，点「重试」只补试暂时失败的通道，测试点保持不变。确认「更新定位」也会尝试恢复。授权被撤销或上次清理失败时，请先按提示恢复授权，再点「停止」清理。

**停止与切换模式**。在首页点「停止」后，定点停止发起新写入，分别清理系统测试通道和 Google 融合定位。清理期间主按钮显示「等待清理」，无法开始新会话。若清理失败，请按提示恢复服务或模拟位置授权，再点「停止」。无 Root 模式下，主按钮恢复为可点的「开始定位」时，定点已没有待清理的通道。清理不会自动开始下一次定位，也不会清除其他应用已经收到的读数。

Google 融合定位的启用或写入请求等待满 15 秒后，首页会提示「尚未确认」。定点继续等待原请求的结果，避免重复操作。没有 Google 服务且无历史待清理记录的设备可以照常使用系统模拟。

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

- 定点提供静止测试点。每轮使用共用抖动样本（精度 4–7 m、速度 0–0.03 m/s、方位 0–3°、海拔 24–36 m、GPS 卫星 7–11 颗与 cn0 30–40），不能据此判断设备实际运动、卫星数量或信号质量。测试不生成 GNSS 状态或 NMEA 观测数据。
- 定点分别尝试 GPS、网络和系统融合测试提供者，同一轮使用相同时间戳，每 5 秒检查自身通道是否被停用。Google Play 服务可用时自动尝试 Google 融合定位。单个来源被拒绝时，检查页会提示，其他可用来源可继续输出。系统保留模拟标记。[Android 测试提供者](https://developer.android.com/reference/android/location/LocationManager#addTestProvider(java.lang.String,%20android.location.provider.ProviderProperties,%20java.util.Set%3Cjava.lang.String%3E)) · [Google 融合定位](https://developers.google.com/android/reference/com/google/android/gms/location/FusedLocationProviderClient)
- 开启 **设置 → Debug**，打开「内置诊断与运行日志」，允许精确位置，点“读取定位”。它分别统计 GPS、网络、系统融合、被动定位和 Google FLP。被动定位只接收其他来源产生的更新。普通“读取定位”离开界面后会取消订阅。
- 首页和内置诊断都用原始坐标核对，距离不超过 1 米、时间不早于当前点生效且年龄不超过 3.5 秒才算新鲜且吻合。内置诊断单独标明坐标吻合度、时效和模拟标记。首页计入一致的读数还必须带 Android 模拟标记。
- 主程序在后台停更时，先检查手机对定点的后台耗电限制。曾在一加上观察到前台服务仍然存在、坐标时间戳却停止变化。新版记录本次最长更新间隔，超过 3.5 秒会提示。若清理提示仍存在，先恢复模拟位置授权，再点“停止”。
- 第三方应用可能使用自己的网络定位、缓存或拒绝模拟位置。内置诊断只能证明定点收到的回调。核对第三方应用时应观察其主动取位结果。

## Root 模式需要逐个勾选应用吗

默认不额外限定系统测试通道的接收范围。可在「设置 → Root 测试范围」选一个主动参与的自有调试应用，仅由系统路径提供测试位置。普通接收端无需获取定点会话接口的直接访问权。

**兼容性变化**。未限定范围时，直接读取会话坐标还要求接收端与定点签名一致、独立 UID、主动声明参与、可调试且具备精确位置权限。普通应用无法直接读取坐标。限定范围后，调试应用也只能通过系统定位接口参与。原先依赖普通应用直接读取的功能不再可用。定点不改动设备已保存的模块作用域。

**核对接收结果**。用独立接收端区分缓存、单次定位和连续回调，记录当前选点生效后的首条有效读数、停止后是否仍有新生成的测试读数。可使用[自有 HMS 对照页](scripts/tests/hms/README.md)。

## 数据处理

- 收藏、最近选择、上次选点和偏好保存在本机。加载 OpenFreeMap 底图会请求浏览区域。提交搜索时，关键词和指定的城市会发给本次参与搜索的服务。请求不会自动附加手机当前位置。
- 高德、百度、腾讯的密钥分别使用 Android Keystore 管理的密钥加密保存在本机。查询时仅发给对应服务商。请用受限密钥，避免在源码、日志或截图中附上密钥。
- 粘贴导入只在点击时读取剪贴板文字。解析高德短链仅向高德提交短链中的标识。
- Root 的测试范围在本机保存所选包名、用户身份号和首次安装时间。会话接口按上文限制读取。详细诊断只允许开启 Debug 的定点自身读取。运行中的坐标只保留在内存里，停止时移除并清空连接列表。升级后首次打开会清理旧的会话和 SDK 坐标副本，保留用户单独保存的首页选点、收藏和测试范围。进程重启不会自动恢复输出。
- 在设置中关闭 Debug 会立即隐藏诊断入口并清除本地诊断汇总。普通定位不会因此停止。手动导出只写入选定文件，内容为版本、模式和汇总数据。已导出的文件由用户自行保管。

## 开发验收台账

### 未发布 · 去标记、样本与节拍抖动、系统侧剥标及设置屏蔽

| 范围 | 本轮处理 |
| --- | --- |
| 主程序内（纯无 Root 即生效） | `MockFix.fill` 移除强制 `setMock(true)`，保留原始 `Location` 标记（Root 送达路径无标记；无 Root 仍由平台打标）。新增 `MockFix.Sample`，每轮生成共享抖动帧（`accuracy` 4–7 m、`speed` 0–0.03 m/s、`bearing` 0–3°、`altitude` 24–36 m、卫星 7–11、`meanCn0` 30–40），同轮系统通道与 Google FLP 共用同一帧。`LocationSessionService` 的 500 ms 写入节拍加入 ±60 ms 抖动；`PlatformDriver.add` 在 API 30+ 优先读取/反射真实 `Provider.getProperties()` 镜像进 `addTestProvider`，读不到时回落合成属性。内部校验不受影响：`DeliveryCheck` 仅校验距离与时效，`PositionCheck` 读取自身进程缓存且所有者不剥标，「收藏当前位置」保留模拟标记过滤 |
| 无 Root + 系统模块（LSPosed 系统框架） | `SessionProvider` 在无 Root 活跃会话期间向系统模块上报 `mock_mask`（不返回坐标，仅附租约心跳）；`SystemLocationHook` 在 `acceptLocationChange` 与 `getLastLocation` 对外部收件人副本剥除平台标记，定点自身与非应用/紧急/绕过/定位源 UID 豁免。新增 `SettingsProviderHook`（含 `SettingsMask` 策略），在系统进程内对非 root/system/shell/定点读取方屏蔽 `mock_location`、`development_settings_enabled`、`adb_enabled`（不写入代次缓存键，停止后恢复）。`GlobalScope.isolateSources` 白名单新增钉钉（`com.alibaba.android.rimet`） |
| 应用侧 hook（目标应用勾选 LSPosed） | `LocationHook.rewrite` 移除强制打标并同步应用每轮 `Sample`；hook `Location.isFromMockProvider` / `Location.isMock` 返回 `false`；`AmapSdkHook` 在存在 `AMapLocation` 时同步 hook `AMapLocation.isMock` 返回 `false`，合成地址「测试位置 …」仅 Debug 开启时写入；会话线程 `DingDianSession` 改名为中性名称 `location-sync`（系统模块线程改名为 `location-sys-sync`） |

**残余面（真机验证前记录）**。

- **纯无 Root（无系统模块，无法在应用内消除）**：Android 平台模拟标记（`isMock` / `isFromMockProvider`）、系统 `mock_location` / `development_settings_enabled` / `adb_enabled` 设置、`getTestProviderEntries` 测试提供者包名暴露、`isProviderEnabled` 状态差异、传感器与 GNSS/NMEA 无伪造、Google FLP 模拟标记、已安装包列表比对。
- **已加载系统模块 / 应用侧 hook 时仍存在的残余面**：`isProviderEnabled` 状态、传感器与 GNSS/NMEA 无伪造、LSPosed 作用域卫生（仅勾选必要目标应用与系统框架）、`XposedBridge` 日志标签。

**本地验证**。108 项常规单元测试（`:core:test` 44 + `:app:testDebugUnitTest` 64）、141 项 Robolectric 回归测试（跳过 1 项可选联网地标样例）和 27 项离线授权与事件脚本检查通过。三模块 Release Lint 0 错误（主程序 2 条既有警告：`AndroidGradlePluginVersion`、`ChromeOsAbiSupport`；`:probe`、`:access` 0 警告）。未签名 Release APK（`0.3.8` / `27`）通过 `aapt2`（包名 `com.nirlvy.locationlab`、不可调试、`arm64-v8a`）与 `zipalign -c -P 16` 16 KB 对齐检查；本机未安装 Python，未运行 `verify_apk.py` 及 Python 脚本单测。未在真机加载本次改动。

**待真机核对**。在无 Root + 系统框架环境下验证外部接收端回调与 `getLastKnownLocation` 标记剥除、定点「核对模拟位置」与「收藏当前位置」仍能识别自身模拟标记、以及外部应用读取 `mock_location` / `development_settings_enabled` / `adb_enabled` 返回 0 且停止后恢复。在纯 Root 与勾选目标应用环境下核对 `isMock` / `AMapLocation.isMock`、非 Debug 地址为空、线程名 `location-sync` 及钉钉源隔离表现。

### 未发布 · Root 兼容检查、会话读取与停止清理

| 优先级 | 复现条件 | 本轮处理 |
| --- | --- | --- |
| 高 | 模块报告有接口，但缺少兼容检查、无法确认紧急定位保护或运行中报告错误 | 拒绝返回测试点，提示具体原因。运行时在服务检查中停止。接口恢复后需手动再启动 |
| 高 | 旧版默认范围允许普通应用直接读取会话 | 以调用方身份、签名、独立 UID、调试标志、参与声明和精确位置授权核对资格。限定范围后关闭所有应用直接读取。默认建议的作用域只保留系统框架 |
| 高 | 首页刚停止、服务尚未收到指令时，重复的开始请求会重新启动。修改前在 Android 9、15 的模拟环境均复现 | 开始和换点分别核对会话及其运行状态。首页和通知栏的旧停止指令不影响后续会话。覆盖移除任务、撤权和恢复清理 |
| 中 | 换点前 1 纳秒生成的样本被计入新点，迟到的受理报告也容易造成误判 | 按样本生成时间筛选。首页区分接口连接、当前点受理与接收端核验。停止后标明等待原因和剩余时间 |
| 中 | 上次会话与 SDK 坐标残留在偏好文件中，Google 融合定位长时间未答复时首页缺少提示 | 清理旧副本，运行点仅存于内存。Google 启用或写入等待 15 秒时显示提示，保留原有清理顺序 |

**方案评审**。与 AGY Gemini Neon High 做了三轮脱敏文字评审。采纳单一状态区、按选点核对报告和停止倒计时。定点和内置诊断使用同一应用身份，Root 系统路径排除该身份，因此由独立的自有接收端核验实际结果。未加入自动自读或额外后台采集。

**本地验证**。101 项常规单元测试、136 项 Robolectric 测试、27 项离线授权与事件脚本检查和 13 项 Python 测试通过。跳过 1 项可选联网地点样例。三模块 Release Lint 无错误，主程序保留 4 条既有警告。未签名 Release 通过包名、不可调试、ARM64 和 16 KB 对齐检查，版本号仍为 0.3.8（27）。

Android 9、12、13、14、15 模拟环境覆盖接口不兼容、手动切换和不自动启动。Android 12～15 覆盖运行中报告故障、服务停止和手动恢复。接口检查使用测试类，首页测试用替身跳过原生地图渲染，覆盖 320 dp 宽和 1.3 倍字体。未在真机系统框架加载本次改动。

**待真机核对**。分别在系统接口可用和不可用的设备上检查首屏、切换模式及大字体排版。用自有接收端核对换点后的首条新读数与模拟标记。撤权、停止、移除任务和重启后检查测试通道及倒计时，区分停止前的缓存、已发出的请求和停止后的新写入。确认收藏、选点和范围设置保留。

### 未发布 · 首页停止后的定位写入

在 Android 9 和 15 的 Robolectric 测试中，点击首页「停止」后延迟 1.65 秒投递服务停止指令，并让 Google 启用请求在这段时间内返回。修复前，两组测试都记录到系统通道合计 6 次、Google 通道 4 次新写入。该延迟由测试主动设置。

首页现在会立即取消待写入的位置。定时任务发现会话已结束就开始清理，旧会话的换点请求不能重新启动或改变新会话。Android 9、10 和 15 回归测试中，点击停止后两类新写入均为 0。清理完成后重新开始和更新选点均通过。

**本地检查**。96 项常规单元测试、96 项 Robolectric 测试、27 项授权与事件脚本检查、13 项 Python 测试通过。跳过 1 项可选联网搜索样例。未签名 Release 构建和 APK 对齐检查通过，主程序 Lint 有 4 条警告、0 个错误。

**华为真机待验证**。在无 Root 模式下启动定位，从首页点「停止」，核对主按钮恢复可用、服务退出和通道清理情况。用自有接收端按生成时间区分停止前的缓存和停止后的新读数。其他应用的提示单独记录，原因尚未确认。

### 0.3.8（27） · 2026-12-27

本版汇总 [0.3.7 发布提交](https://github.com/Nirlvy/locationlab/commit/924a38b289747910e0fcee150783c2b9092d1fcf) 以来的修改。[0.3.8 更新说明](docs/releases/0.3.8.md)。包名、定点专用签名和最低 Android 版本保持不变。

**安装架构**。从 0.3.8 起，正式版只包含 `arm64-v8a`。签名前检查 ARM64 地图库、ELF 架构和 16 KB 对齐。32 位系统请继续使用 0.3.7 发布页中的双架构 APK。

| 优先级 | 复现条件和原表现 | 修复后的验收结果 |
| --- | --- | --- |
| 高 | 融合定位初次注册失败，此后 12 次健康检查都未恢复，核对只显示两条正常通道 | 对暂时性失败开放一次补试。旧弹窗、撤权和清理失败不能重新接入。已测部分可用、重试恢复和设备不支持 |
| 高 | Google 融合定位尚未确认关闭时可以进入 Root | 启用、写入和关闭顺序执行。关闭失败跨进程保留标记，待清理时两种模式都不能新开 |
| 高 | Root 作用范围无法限定到一个自有调试应用 | 增加主动参与和身份检查。已测受限读取、异用户、撤权、安装变化和系统模块失联，不自动扩大范围 |
| 中 | 切换选点后仍显示旧受理次数，系统模块掉线时仍可能只显示应用模块在线 | 当前点、会话累计分别显示。锁内读取实时连接能力，提醒定时中断。已测迟报、同毫秒更新和关闭 Debug |
| 中 | 同一条 4 秒前的读数在首页已过期、诊断仍显示吻合 | 两处时效统一为 3.5 秒。诊断分开显示坐标、时效和模拟标记 |
| 高 | 停止时恰好撤销模拟位置授权，系统静默忽略移除操作。模拟驱动中仍有 3 个通道，清理记录只剩 2 个 | 移除后复查授权。恢复授权并重建会话后可清理全部通道，未授权时不能启动 |
| 高 | 粘贴带排版负号或不换行空格的经纬度会进入联网搜索分支。缺值或重复的 `geo:` 参数可能误选占位点或第一个点 | 识别这些负号和空格。分号分隔的数字、缺值或重复的 `q` 在本机报错。名称里的 `%26` 和 `%2B` 分别显示为 `&` 和 `+` |
| 中 | Android 9、10 先返回 31 秒前的旧位置，随后才有新读数，原订阅已提前结束 | 旧版连续订阅在原有 20 秒内继续等待，接受有效读数后释放。取消或超时后不再回调，明确标记为模拟的读数不能存为当前位置 |
| 中 | 旋转屏幕后，收藏名称草稿丢失，移除确认框可能留在旧页面，分批返回的搜索结果被误标为已完成 | 在内存中保留名称和光标，旋转时取消未确认的移除操作。保留已返回的地点并提示搜索暂停，用户重新点击才发起请求 |
| 中 | 640 × 320 dp 横屏预留 24 dp 顶部空间后，结果区高度为零 | 可用高度不足时，筛选栏随结果滚动，收藏按钮可以完整显示 |
| 低 | 包名迁移后，搜索和分享请求仍报告旧包名 | 请求头随当前构建的包名和版本更新 |

**本地验证**。96 项常规单元测试、94 项 Robolectric 测试、27 项模拟授权与事件脚本检查、13 项 Python 测试通过。Robolectric 覆盖 Android 9、10、15，包括公开地标和分享短链样例。Debug 和未签名 Release 构建通过，验证包名、版本、不可调试、ARM64 和 16 KB 对齐。三个 Android 模块 Lint 无错误，主程序保留 4 条关于旧 API 常量、Gradle 更新和 ChromeOS 架构的警告。

**兼容性评审**。与 AGY Gemini Neon High 复核文字方案后，采纳按用户操作补试、限定范围失效即停、等待异步清理期间冻结开始和切换。未提高周期频率，已有样本字段和换点即时更新逻辑继续使用。首页测试在替代原生地图渲染的环境下覆盖 320 dp 宽、横屏和 1.3 倍字体。[HMS 对照页](scripts/tests/hms/)用官方 Location Kit 6.16.0.302 编译通过，另有 10 项本地临时服务替身测试通过。HMS 对照源码不进入正式 APK。

**真机验证待完成**。在同一台测试机上，分别验证授权、撤权和停止清理，覆盖安装后确认收藏与设置保留。用两个自有调试应用验证限定范围，记录换点后首条新读数、5 秒和 15 秒命中数、熄屏与唤醒后的停更间隔。核对停止后是否还有新产生的测试读数，缓存另记。厂商 SDK 和目标界面各自记录。本轮没有实测手机、长时待机或第三方应用。

## 从源码构建

Windows 下使用 PowerShell 7、JDK 17、Android SDK Platform 37 和 Build Tools 36.0.0。配置 `JAVA_HOME` 和 `ANDROID_HOME`，或在工作区的 `local.properties` 指定 `sdk.dir`。首次下载 Gradle 和依赖需要网络。发布元数据测试另需 Python 3。

```powershell
# 无需本地签名材料即可检查单元测试、未签名 Release 和 Lint
./build.ps1 -Tasks @('-PunsignedRelease=true', ':core:test', ':app:testDebugUnitTest', ':app:assembleRelease', ':app:lintRelease', ':probe:lintRelease', ':access:lintRelease')
./scripts/tests/mock-location.test.ps1
python -B -m unittest scripts.tests.test_release_metadata scripts.tests.test_verify_apk scripts.tests.test_compare_location
python -B scripts/verify_apk.py app/build/outputs/apk/release/app-release-unsigned.apk

# 可选的搜索、收藏和定位授权测试，首次运行需下载 Robolectric 依赖
$uiTests = @('-PunsignedRelease=true', '-I', 'scripts/tests/search-ui.gradle', ':app:testDebugUnitTest')
foreach ($name in 'SearchScreenTest','LocationAccessTest','GoogleCleanupTest','ProviderRecoveryTest','RootTestScopeTest','SessionHomeTest','SessionStatusTest') {
    $uiTests += @('--tests', "*$name")
}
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

### 厂商 SDK 对照

[华为 HMS 对照页](scripts/tests/hms/README.md)仅在自有调试工程里读取缓存和连续回调。使用其他已获授权的官方 SDK 时，先核对 SDK 版本和返回坐标系，再按缓存、单次请求、连续回调、页面结果分开记录。选择相同的公开测试点，轮换两种模式的顺序。设备只用代号，未测项留空。

```powershell
# 查看 CSV 模板，然后汇总本地记录。脚本不连接设备
python -X utf8 -B scripts/tests/compare_location.py --help
python -X utf8 -B scripts/tests/compare_location.py ./outputs/comparison.csv
```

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
