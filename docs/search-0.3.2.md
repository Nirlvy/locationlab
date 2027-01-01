# 定点 0.3.2 地点搜索

> 历史记录说明：0.3.2 的单来源选择与「外部地图搜」入口已在 0.3.3 移除，当前搜索固定为多源，操作说明见 [README](../README.md#搜更多地点)。下文保留 0.3.2 实测样例与校验结果。

## 公开地点实测

下表用 2026 年 12 月 19 日获取的公开查询响应，对比同一批数据在 Photon 首次查询和定点补搜、筛选后的结果。测试只使用公开地点名。每家手机的系统地址服务可能有不同结果。名称相同的多个入口和分店仍需核对地址。

| 搜索内容 | Photon 首次返回 | 定点处理后 |
| --- | --- | --- |
| 上海环球港 | 仅上海环球金融中心 | 环球港购物中心 |
| 上海市普陀区环球港 | 0 条 | 环球港购物中心 |
| 上海七宝万科广场 | 0 条 | 七宝领展广场 |
| 广东省深圳市南山区深圳湾科技生态园 | 0 条 | 深圳湾科技生态园 |
| 北京市朝阳区三里屯太古里 | 0 条 | 南区、西区、北区共 3 条 |
| 浙江省嘉兴市桐乡市乌镇 | 0 条 | 首条为嘉兴市的乌镇镇 |
| 选上海后搜环球港 | 首条在常州 | 环球港购物中心 |
| 上海虹桥站 | 首条为上海虹桥站 | 首条不变，只查一轮 |
| 深圳湾科技生态园 | 首条为深圳湾科技生态园 | 首条不变，只查一轮 |
| 选上海后搜人民广场站 | 首条为人民广场站公园 | 首条为上海的人民广场，仍需核对站点和入口 |

城镇地名查询分别返回乌镇 1 条、西塘 20 条、周庄 20 条，含其他地区的同名地名。该来源适合乡镇和村庄，对门店的覆盖有限。[Open-Meteo / GeoNames](https://open-meteo.com/en/docs/geocoding-api) · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) · [免费接口使用条款](https://open-meteo.com/en/terms)

高德单地点分享验证使用了四条公开链接。四条均返回一次 HTTP 302。程序读取响应里的地点信息，未访问跳转目标。以下为定点默认显示的 GCJ-02 经度、纬度。这些示例只能验证链接解析，不代表实地测量精度。

| 链接出处 | 解析结果 | 经度、纬度 |
| --- | --- | --- |
| [北京体育大学](https://glxy.bsu.edu.cn/docs/2025-07/0b49107c8f4c420d8490fbd0407c465e.pdf#page=2) | 北京体育大学（西门） | 116.314179, 40.023595 |
| [汉中市人社局](https://rsj.hanzhong.gov.cn/hzrsjwz/rsgl/202605/a0e66bbcbb164e5aa6065f58fc4aaf4c.shtml) | 陕西航空职业技术学院（北门） | 107.027028, 33.023181 |
| [芜湖市市场监督管理局](https://amr.wuhu.gov.cn/xwdt/tzgg/8817534.html) | 芜湖市市场监督管理局 | 118.402678, 31.378000 |
| [聊城大学](https://phys.lcu.edu.cn/xygk/xyjs/index.htm) | 聊城市东昌府区湖南路 | 115.995572, 36.430680 |

## 安装与检查结果

一加 PKG110（Android 17）从 0.3.1 同签名覆盖升级到 0.3.2，接收端保留 0.2.1。安装后核对了主程序文件校验值、文字分享入口和高德地图搜索请求的处理程序。手机处于锁屏状态，本轮没有在这台手机上点击地图或搜索按钮。收尾检查时，定点和接收端都没有活动服务，之前为测试临时安装的百度地图、腾讯地图已卸载。

| 检查 | 结果 |
| --- | --- |
| 常规单元测试 | 78 项通过，其中 18 项覆盖这次扩展的外部搜索和导入 |
| 界面测试 | 13 项通过，包含 Android 15 环境的联网搜索和导入 |
| 权限及时间线脚本 | 24 项通过，使用本地样例 |
| 构建与静态检查 | Debug、Release 构建及 Lint 零错误。主程序保留两处兼容旧 Android 的内联常量提示，Release 另有 Gradle 版本提示 |
| 安装包检查 | 主程序签名、ZIP 对齐与原生库对齐符合目标 ABI。与 0.3.1 使用相同证书。接收端文件与已发布的 0.2.1 一致 |
| 源码复核 | 解压到独立目录，使用新测试证书和已有依赖离线构建，78 项测试再次通过。主程序 231 个、接收端 109 个 APK 内文件与发布版逐项一致 |

## 数据和验证范围

- 默认保留系统地址服务和 Photon。Photon 首先查询原文，识别到地名且原结果匹配不足时，再查去掉行政区前缀的关键词，必要时加上城市重试。同一次搜索最多 3 个不同查询。按城市筛选有赖于数据中的行政区信息。行政区名称表含 337 个城市或地区前缀和 2,946 个下级区划名称，仅参与拆词，不提供坐标。[名称来源](https://github.com/modood/Administrative-divisions-of-China) · [Photon 接口](https://github.com/komoot/photon/blob/master/docs/api-v1.md) · [© OpenStreetMap 贡献者](https://www.openstreetmap.org/copyright)
- [高德地点搜索](https://lbs.amap.com/api/webservice/guide/api-advanced/newpoisearch)、[百度地点检索](https://lbsyun.baidu.com/docs/webapi/placev3/guide/webservice-placeapiV3/interfaceDocumentV2)和[腾讯地点提示](https://lbs.qq.com/service/webService/webServiceGuide/webServiceSuggestion)需要分别配置自己的 Web 服务凭据。未提供真实密钥，已用样例验证请求参数、响应解析、坐标转换、密钥隔离、错误显示和结果合并。未验证实际账户的权限、额度或检索结果。
- 在电脑的 Robolectric 环境检查 Android 9、15 的城市选择、来源切换、外部地图请求、剪贴板、分享回填、收藏和选点。联网用例使用 Android 15 测试环境中的定点搜索界面，访问公开地点服务。测试未启动定位模拟。实际地图客户端、网络和接口可用性都会影响结果。
- 复现界面测试时需要 JDK 17 和 Android SDK，首次运行需下载测试依赖。以下命令包含联网用例，去掉 `-PpublicSearchSample=true` 即跳过对公开地点的请求。

```powershell
./build.ps1 -Tasks @('-I','scripts/tests/search-ui.gradle','-PpublicSearchSample=true',':app:testDebugUnitTest','--tests','*SearchScreenTest')
```
