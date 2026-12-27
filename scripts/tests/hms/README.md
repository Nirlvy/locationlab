# 华为 HMS 前台定位对照

在已获授权的自有 Android 调试工程中使用 [HmsLocationCheckActivity.java](HmsLocationCheckActivity.java)。这个页面只读华为 Location Kit 的最近缓存和连续回调。宿主使用自己的包名、开发配置和签名，无需访问定点进程。定点的正式 APK 不包含这个页面或 HMS 依赖。

## 接入自有调试应用

1. 选用 Android 9 及以上的测试设备，调试项目用 Java 8 或更新版本、compileSdk 31 或更高。按[华为官方接入指南](https://developer.huawei.com/consumer/cn/doc/hmscore-guides/integrate-as-sdk-0000001050168936/)完成宿主的 SDK 配置、隐私告知和用户同意。本例编译使用 `com.huawei.hms:location:6.16.0.302`。[版本说明](https://developer.huawei.com/consumer/cn/doc/hmscore-guides/version-change-history-0000001050986155/)
2. 将 Java 文件复制到宿主的 `src/debug/java/dev/nirlvy/locationlab/qa/`。在宿主 `src/debug/AndroidManifest.xml` 的 `<application>` 内注册测试页。

```xml
<activity
    android:name="dev.nirlvy.locationlab.qa.HmsLocationCheckActivity"
    android:exported="false" />
```

3. 在宿主自己的调试菜单按钮中打开页面。宿主需已声明粗略和精确位置权限，并由用户授予前台精确位置。打开系统定位后再点“开始读取 15 秒”。页面不申请后台定位。

```java
startActivity(new android.content.Intent(
    this, dev.nirlvy.locationlab.qa.HmsLocationCheckActivity.class));
```

若要参与定点的 Root 限定范围测试，在该调试应用**已导出的主页**下另加下方 `intent-filter`，保留原有启动入口。只在 debug 清单中声明。测试页本身保持不导出，打开主页不会启动读取。使用独立 UID，在定点中手动选择该应用。仅核对 HMS 本身时可省略这一步。

```xml
<intent-filter>
    <action android:name="com.nirlvy.locationlab.action.TEST_RECEIVER" />
    <category android:name="android.intent.category.DEFAULT" />
</intent-filter>
```

## 如何判读

- 输入与 SDK 返回值同坐标系的公开参考点，经度在前。本页不转换坐标。输入仅供本轮比对，不导出原始位置、设备标识或密钥。
- 最近缓存单独展示，可能为空或早于本次读取。连续样本按系统单调时钟比较，时间不早于点击开始、早于或等于当前时间、年龄不超过 3.5 秒且比上一条有效样本新的读数才计入。1 米内命中数和带模拟标记的数量分别统计。
- 首次命中从本页开始读取时计时。可将这个耗时填入[离线对照表](../compare_location.py)的 `first_ms`，用独立场景名区分读数延迟和换点延迟。正常订阅、观察满 15 秒仍未命中才填 `timeout`。未授权、请求失败、取消及未核对的字段留空。
- 点停止、离开页面或观察到期会取消订阅。若订阅在退出后才获确认，会再次取消。请求本身也设置了 15 秒有效期。出现未确认取消时，应先核对宿主的定位状态。[接口说明](https://developer.huawei.com/consumer/cn/doc/HMSCore-References/fusedlocationproviderclient-0000001050746169/) · [请求有效期](https://developer.huawei.com/consumer/cn/doc/HMSCore-References/locationrequest-0000001050986189/)

## 编译检查

在定点仓库根目录执行 `./scripts/tests/hms/check-compile.ps1`。脚本只编译测试页，用 JDK 17、Android API 37 和华为官方 Maven 的公开接口包，文件留在本地 `.tools/`。不会启动 Gradle、打包或签名。确认真实回调仍需在宿主项目和支持 HMS 的设备上实测。
