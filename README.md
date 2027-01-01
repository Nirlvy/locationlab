# 栖点 · Locus

Android 固定位置测试工具（原「定点 · LocationLab」），支持 **Android 9+ / ARM64（`arm64-v8a`）**，单 APK 集成地图选点、多源搜索、收藏与内置诊断。仅支持 32 位应用的设备请使用 [0.3.7（26）](https://github.com/Nirlvy/locationlab/releases/tag/v0.3.7)。

[最新正式版](https://github.com/Nirlvy/locationlab/releases/latest) · [发布记录](https://github.com/Nirlvy/locationlab/releases) · [Actions 构建](https://github.com/Nirlvy/locationlab/actions/workflows/publish-locationlab.yml)

## 主要功能

- **地图选点与多坐标系**：默认 GCJ-02（经度在前），支持一键切换 BD-09 / WGS84、地图拖拽点选、坐标输入，以及高德/百度标注链接与 `surl.amap.com` 短链本机解析；选点与运行中会话独立，换点需手动确认。
- **免 Key 多源搜索与收藏**：同时查询系统 Geocoder、Photon（OSM）与城镇地名（GeoNames），可选配置高德 / 百度 / 腾讯 Web 服务 Key（Android Keystore 本机加密保存）；收藏与最近选择独立，支持「收藏当前位置」。
- **无 Root 模拟模式**：通过系统测试提供者（GPS / 网络 / 融合）与 Google FLP 输出位置，内置 500 ms ± 60 ms 节拍抖动、每轮重采样帧元数据、API 30+ 真实通道属性镜像、熄屏唤醒锁与停止/撤权恢复清理；无入口时支持 `./scripts/mock-location.ps1` ADB 授权与事件时间线排查。
- **Root / LSPosed 模块模式**：勾选「系统框架」后可免开发者选项模拟授权运行（支持限定单个自有调试应用范围），并在无 Root 会话叠加系统侧送达剥标、缓存 fill 与 `SettingsProvider` 屏蔽（栖点自身豁免）；目标应用勾选后支持按 3.5 秒租约门控的 `isMock`/`isFromMockProvider`/`AMapLocation` 公开可信度适配，以及高德/钉钉独立的「基站与 NMEA 隔离」和「Wi-Fi 扫描隔离」开关。
- **内置诊断与隐私边界**：Debug 默认关闭，开启后可查看各通道回调与导出不含坐标/密钥的汇总统计；运行坐标仅存内存，停止即清空。

## 安装与迁移

当前源码包名为 `com.nirlvy.locus`（沿用原正式签名）。从 `com.nirlvy.locationlab`（0.3.6–0.3.8）或 `dev.nirlvy.locationlab`（0.3.5 及更早）迁移时将作为独立应用安装，不会自动继承数据：请先在旧版停止定位并完成清理，安装栖点后重新授权、选择模拟位置应用或配置 LSPosed 作用域并重启。

## 开发验收台账

### 未发布变动（基于 0.3.8 / 27）

- **主程序与搜索**：去除 `MockFix` 强制打标并新增每轮共享抖动 `Sample`、500 ms ± 60 ms tick 抖动、API 30+ 通道属性镜像、FLP 延迟启用帧时间戳修正；修复 OkHttp 15 秒总超时搜索卡死、收藏快照缓存；更换包名 `com.nirlvy.locus`、品牌「栖点 · Locus」与纯矢量自适应图标（未签名 Release APK 降至 20.45 MiB）。
- **系统与应用模块**：Root 兼容检查（AOSP 自 API 35 起具备 `mEmergencyHelper`）与停止/换点边界加固；无 Root 活跃会话系统侧送达剥标与缓存 fill（`SYSTEM_UID` 专享，经 `getPermittedLocation` 保持精度，所有者豁免）及 `SettingsProvider` `call`/`query` 屏蔽；应用侧 `SIGNAL_TOKEN` 无坐标信号门控、拆分基站/NMEA 隔离与 Wi-Fi 扫描隔离（默认关闭）、补齐 `AMapLocation` 公开 `getTrustedLevel`/`setTrustedLevel` 严格直通校验；Debug 保留系统故障详情。
- **残余面（真机验证前记录）**：纯无 Root 无法消除平台模拟标记（缓存/单次/回调）、Google FLP 标记、传感器/GNSS/NMEA 无伪造、`mock_location`/开发者设置，以及设备相关的 `isProviderEnabled`、模拟器识别与第三方包名检测；加载模块后仍存在 `isProviderEnabled`、传感器/NMEA、LSPosed 作用域卫生、日志标签与会话前客户端设置缓存。
- **本地验证（非真机）**：114 项常规单测、149 项 Robolectric 回归（跳过 1 项可选联网用例）、27 项模拟 ADB 脚本检查、13 项 Python 单测、三模块 Release Lint 0 错误（`:app` 2 条既有警告）；`aapt2`（`com.nirlvy.locus` / `栖点` / `arm64-v8a` / 不可调试）与 16 KB 对齐检查通过。真机系统框架、目标应用与桌面图标效果待实测。

已发布版本实测与更新说明留存于 `docs/`：[0.3.8](docs/releases/0.3.8.md) · [0.3.7](docs/releases/0.3.7.md) · [0.3.5](docs/review-0.3.5.md) · [0.3.3](docs/review-0.3.3.md) · [0.3.2](docs/search-0.3.2.md) · [0.3.1](docs/review-0.3.1.md) · [0.3.0](docs/review-0.3.0.md)。

## 从源码构建

Windows 下需 PowerShell 7、JDK 17、Android SDK Platform 37 与 Build Tools 36.0.0（Python 3 用于发布元数据检查）。

```powershell
# 常规单测、三模块 Release Lint、未签名 APK 与脚本回归
./build.ps1 -Tasks @(':core:test', ':app:testDebugUnitTest', ':app:lintRelease', ':probe:lintRelease', ':access:lintRelease')
./build.ps1 -Tasks @('-PunsignedRelease=true', ':app:assembleRelease')
./scripts/tests/mock-location.test.ps1

# 7 组 Robolectric 回归（首次自动下载依赖）
$uiTests = @('-PunsignedRelease=true', '-I', 'scripts/tests/search-ui.gradle', ':app:testDebugUnitTest')
foreach ($name in 'SearchScreenTest','LocationAccessTest','GoogleCleanupTest','ProviderRecoveryTest','RootTestScopeTest','SessionHomeTest','SessionStatusTest') { $uiTests += @('--tests', "*$name") }
./build.ps1 -Tasks $uiTests

# ADB 模拟位置授权 / 撤销 / 停更时间线（仅操作 com.nirlvy.locus）
./scripts/mock-location.ps1 [-Action Allow|Revoke|Timeline]
```

项目结构：`app/`（主程序与模块）、`core/`（纯逻辑与单测）、`access/`（共用权限与组件）、`probe/`（内置诊断）、`scripts/`（授权、APK 校验与 [HMS 对照](scripts/tests/hms/README.md)）。

地图数据 [OpenStreetMap](https://www.openstreetmap.org/copyright) · 省市区词表 [许可](app/src/main/assets/licenses/city-names.txt) · Root 设计参考 [FakeLoc (MIT)](app/src/main/assets/licenses/FakeLoc-MIT.txt)。
