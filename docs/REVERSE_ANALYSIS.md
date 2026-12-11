# 雅迪智行 逆向分析报告

样本：base.apk   分析日期：2026-12-10

## 1. 样本指纹
- 包名 com.yadea.smartmoto / 应用名 雅迪智行
- 版本 8.8.14 (versionCode 88140)
- SHA-256 891daa90e3d413fc59e9fa5bb70f0b5fc778f401eec5b66d66ecdb0f554af298
- minSdk 26 / targetSdk 34 / 仅 arm64-v8a（58 个 so）
- 渠道 XIAOMI
- 加固 360（libjiagu_a64.so 1.5MB + assets/.jgapp=098566f10593bf5a）
- 16438 文件，解包 364MB

## 2. 架构
Flutter + 原生混合（flutterProjectType=module, flutterEmbedding=2, flutter_boost 混合栈）。
原生约 230 Activity、1867 layout、5504 string；Flutter 500 业务 dart（get/dio/pointycastle/sqflite/webview）；原生↔Flutter 用 Pigeon。

三层加固：
1. classes.dex 仅 4 壳类（com.stub.StubApp / com.tianyu.util.*），真实代码 InMemoryDexClassLoader 运行时解密到内存，不落盘（内存扫 dex 魔数命中 0）
2. assets 1173 个文件替换为 1 字节占位
3. 真实资源加密在 raw/libnativesoHelper_1.ogg（57.8MB），libjiagu 运行时解密

Flutter 层未加固：libapp.so 是 Dart 3.2.6 AOT，Blutter 完整还原（asm_disassembly.zip）。

## 3. 功能地图
底部 5 Tab（实测）：发现/商城/爱车/服务/我的。
车辆控制：启动关机、解锁安防、灯光、动力操控(TCS/ABS/限速/能量回收)、电池充电、仪表主题、OTA(整车/部件/WiFi直连)、诊断、家庭共享、配件(胎压/雷达/摄像头/把手锁/尾箱)、行车记录仪。
数字钥匙：小米/OPPO/vivo 车钥匙、NFC、华为穿戴。
导航：高德 v10.5.2 + 百度 v8.2.0 双引擎，骑行/锁屏导航、轨迹、投屏、HUD。

## 4. 后端接口
103 个，见 analysis/api_endpoints.txt。若依脚手架风格。
关键域：user/login、user/third-auth、blog/essay*(社区)、userBike*(车辆)、mall/*(商城)、userappruleinfo/*(积分签到)、userBikeSkin/*(皮肤)、user/user-rank-detail/*(榜单)、msg/*、system/operation-position/*(运营位)。
重要：vehicle_info_entity 只有 remMileage/soc1/soc2/batteryCount，无 totalMileage。总里程不在云端。

## 5. 请求签名算法（已还原）
CommonParamsInterceptors.onRequest:
  plain = "gatewayTimestamp=" + ts + "&json=" + jsonEncode(body)
  sign  = AesUtils.encrypt(plain)
  加 gatewaySign=sign, gatewayTimestamp=ts; Content-Type: application/x-www-form-urlencoded
AesUtils.encrypt:
  密钥 NativeKeyBridge.getAesSecret()（MethodChannel 到原生，不在 Flutter 层）
  AES-CBC-PKCS7，IV 随机，package:encrypt 把 IV 拼密文前再 base64
  gatewaySign = base64( IV[16] || AES-CBC(plain, key=utf8(secret)) )
header 硬编码 appKey "<REDACTED_OFFICIAL_APP_KEY>"、Bearer、bike-series-code、zh_CN。

## 6. 车机 BLE 数据（核心）
指令（实测，明文 3 字节 07 01 [码]，见 analysis/ble_commands.txt）：
  01 锁 / 02 解锁 / 03 寻车 / 04 开机 / 09 座垫 / 0D 车况 / 0E 关机 / 0A ODO清零
TtpInfo 298 字段（见 analysis/ble_fields.txt）关键：
  currentOdoValue 总里程 / currentTripValue 本次 / remainingMileage 续航
  pBElectricitySoc/sBElectricitySoc/totalBatterySoc 电量
  batteryTemperature/busbarVoltage/busbarCurrent
  speedGear/maxSpeedLimitMode/tcsWorkMode/energyRecovery
  faultCode0..15/gpsStatus/gsmStatus/wifiStatus/latitude/longitude
另有 PanelInfo(mileage/soc/speed/voltage)、ScooterStatusInfo.TotalMileageData.getTotalMileage():double。
结论：总里程只在 BLE，云端没有。BLE 类结构 dump 见 blecontrol.json（81 类）。

> ⚠️ 更正（2026-12-10 晚复核，详见 analysis/ble_protocol_findings.md）：
> 「明文 3 字节 07 01 [码]」只对应 `BleBicycleControlCommands$ClassicCommands`，看名字是旧版指令集；8 条指令的名字对得上，字节值没有出处。
> 官方 SDK 的主体 `BleBicycleCommandManager` 有帧头 / 指令号 / 长度 / 帧尾、校验（`getCheckResult`）、自增字节和版本字段；
> 连接流程带鉴权（`isSupportToken` / `isAuthVersion2` / `isSupportHandshake`，令牌由 `NetTokenHelper` 联网获取）。
> 回包 `TtpInfo` 有 298 个字段，里程、电量、电压是 float。**协议层需要按真车 HCI 抓包重做，不能按本节的 3 字节格式实现。**

## 7. SDK 与权限
推送全通道：极光/个推/华为/小米/OPPO/vivo/魅族/荣耀，:pushservice 进程。
监控 Bugly/RMonitor/MMKV/mars xlog/X5；地图 高德+百度；语音 百度TTS/讯飞；媒体 FFmpeg/ijkplayer/libpag/Glide；支付 支付宝/微信/QQ/微博；分析 易观。
81 库版本见 analysis/sdk_deps.txt。124 条权限，重点：后台定位、蓝牙全套、READ_PRIVILEGED_PHONE_STATE、REQUEST_INSTALL_PACKAGES、SYSTEM_ALERT_WINDOW、mediaProjection。

## 8. 关键发现
1. 用户车 G26II-M 无 IoT 卡（无 gsmStatus、无服务状态、定位仅连接时更新）→ 车机不上报云端，数据只能走 BLE。
2. 总里程 App 界面不展示（官方小部件字段也无 mileage/odo），仅车机 BLE 有。
3. 车机 BLE 广播名 YD 开头（如 YD6407244E），用可解析私有地址 RPA，连接需从系统配对表取设备对象。
4. 开发者路径泄露：/Users/rick/Desktop/rick/yadea/code/yadea_innder_cureent/。
5. 存在内测账号白名单（"该账号未配置为内测账号"）。

## 9. 产物索引（docs/analysis/）
- AndroidManifest.decoded.xml  反编译清单（918 行，全组件/权限/meta-data）
- api_endpoints.txt            103 接口
- ble_fields.txt               TtpInfo 等 11 实体全字段
- ble_commands.txt             BLE 指令表
- blecontrol.json              BLE 包 81 类方法签名 dump
- pp.txt                       Flutter 对象池字符串
- objs.txt                     Dart 对象/类型映射
- asm_disassembly.zip          Flutter 全部 Dart 类反汇编
- res/strings.xml              原生文案
- res/layout_list.txt          1867 布局名
- native_libs.txt              58 so
- sdk_deps.txt                 81 库版本
- raw/libapp.so, libflutter.so Flutter 原始库
原始 APK：~/Downloads/base.apk（230MB，未入仓库）

## 10. 未突破项
- Java 业务源码：360 dex 抽取加固，静态脱壳失败，需运行时 dump + 逆向 libjiagu。本项目改用运行时反射/hook 绕过。
- AES 密钥明文：在 native 层，无 root 拿不到。本项目走纯 BLE 不需要云端签名，规避。
- BLE 服务/特征 UUID 与回包字节偏移：需真机联调（见 HANDOVER.md 第 7 节）。
