# 雅迪里程（YadeaOdo）交接文档

> 面向接手人。读完本文即可独立继续开发或联调。
> 最后更新：2026-12-10

---

## 1. 这个项目是什么

一个独立的 Android App，通过蓝牙（BLE）直连雅迪电动车车机，读取车机里的**总里程、电量、剩余续航**等车况数据，存成本地历史，并显示在小米桌面小部件上。

**为什么要做**：雅迪官方 App「雅迪智行」的车辆页只显示剩余续航和电量，**不显示总里程（ODO）**。总里程只存在于车机 BLE 协议里。本项目补上这块，并把数据持久化供查看趋势。

**边界（重要）**：
- 只做本地 BLE 读取与展示，**不连云端、不碰雅迪账号体系**。
- 解锁功能交给小米系统车钥匙，本项目**不重复实现解锁**，只做数据查看 + 部分车辆设置。
- 不修改雅迪官方 App，不重打包，不脱壳。

---

## 2. 当前状态

| 维度 | 状态 |
|---|---|
| 代码功能 | **全部完成**（8 个页面 + 小部件 + 同步服务 + 调试面板） |
| 构建 | **可用**，两种方式（见第 5 节） |
| 安装 | 已装到小米 14，运行正常 |
| 真实数据 | **未联调**，当前界面显示的是演示数据 |
| 当前待办 | 协议层要按真车抓包重做，不是填几个参数就行（见第 3 节第 3 条、`docs/analysis/ble_protocol_findings.md`） |

界面已用演示数据完整渲染，所有页面、跳转、统计、图表、小部件都验证过显示正常。只差把演示数据换成车机真实数据。

---

## 3. 关键背景知识（接手必读）

这些是逆向分析原包得到的事实，决定了为什么这么设计：

1. **总里程只在 BLE 里**。云端接口返回的车辆实体（`vehicle_info_entity`）只有 `remMileage`（续航）、`soc1`/`soc2`（电量），**没有 totalMileage**。所以必须走 BLE。

2. **车机 BLE 状态实体是 `TtpInfo`，共 298 个字段**，包含 `currentOdoValue`（总里程）、`currentTripValue`（本次里程）、`remainingMileage`（续航）、`pBElectricitySoc`/`sBElectricitySoc`（主副电池电量）等。字段名见 `docs/analysis/blecontrol.json`。

3. **车控指令是明文 3 字节**，格式 `07 01 [码]`，已实测：
   - 锁车 `07 01 01`、解锁 `07 01 02`、寻车 `07 01 03`、开机 `07 01 04`、座垫 `07 01 09`、车况查询 `07 01 0D`、关机 `07 01 0E`、ODO 清零 `07 01 0A`。
   - ⚠️ **2026-12-10 晚更正**：这 8 条只对应官方 SDK 的旧版指令集 `ClassicCommands`，字节值没有出处。官方 SDK 的主体协议有帧头 / 长度 / 校验，并且连接后要先鉴权。现有的 `Protocol` / `BleClient` / `TtpParser` 按这 3 字节写的，连真车读不出数据。做法见 `docs/analysis/ble_protocol_findings.md`：先用官方 App 抓一次蓝牙 HCI 日志（解析脚本 `tools/hci_parse/`），再按真实帧重写协议层。

4. **车机用可解析私有地址（RPA）**，MAC 会变。所以连接时不能直接用记录的 MAC，要从系统配对表取设备对象（代码已处理）。

5. **BLE GATT 是独占的**。同一时刻只能有一个 App 连车。但实测小米车钥匙走的是系统级 HID 连接，与 App 层 GATT 不冲突，可共存。雅迪 App 在后台会反复扫描连接，联调时若连不上，先杀掉雅迪 App 后台。

6. **原包是 360 加固 + Flutter 混合架构**。本项目不依赖反编译原包代码，只用它分析出的协议事实。

---

## 4. 架构

```
表现层  8 个 Activity + OdoWidget（小部件）
   │
业务层  SyncManager（同步调度/单会话锁/超时）
   │     SyncService（前台服务，定时 + 失败退避）
   │
协议层  BleClient（GATT 连接/订阅/收发）
   │     Protocol（协议常量，联调改这里）
   │     TtpParser（回包字节 → 数值）
   │
数据层  OdoDb（SQLite 历史）
         OdoStore（最新快照 + 设置，SharedPreferences）
         TtpData / TtpStore（全量车况字段）
```

**同步流程**（一次会话 ≤ 2.2 秒）：
```
connectGatt → discoverServices → 订阅通知 → 发 07 01 0D → 收回包 → 解析入库 → disconnect
```

**数据流**：解析出的 `TtpData`（扁平 key-value）同时供小部件和各二级页读取；页面只读缓存，不主动发起连接，避免与车钥匙抢。

---

## 5. 构建与运行

工程位置：`<项目根目录>/yadea-odo`

### 方式 A：命令行构建（推荐，本机已验证可用）

```bash
cd <项目根目录>/yadea-odo
bash build_standalone.sh        # 产物：YadeaOdo.apk
adb install -r YadeaOdo.apk
```

依赖 Android SDK（build-tools 35 + platform 34），装在 `/opt/homebrew/share/android-commandlinetools`。无需 Gradle、无需 Android Studio。

### 方式 B：IDE（IntelliJ IDEA / Android Studio）

用 IDEA 打开本目录，识别为 Gradle Android 工程（settings.gradle + app/build.gradle）。首次 sync 会联网下载 AGP 7.4.2。本机无 Android Studio，方式 A 更可靠。

### 运行到手机

手机开 USB 调试或无线调试，`adb devices` 能看到设备后 `adb install -r`。

---

## 6. 代码地图

```
app/src/main/
├── AndroidManifest.xml
├── java/com/yadea/odo/
│   ├── MainActivity.java          概览页（主入口）
│   ├── BatteryActivity.java       电池详情
│   ├── LightActivity.java         灯光控制
│   ├── DriveActivity.java         驾驶设置
│   ├── StatusActivity.java        车辆状态
│   ├── FaultActivity.java         故障诊断
│   ├── HistoryActivity.java       记录 + 趋势图
│   ├── MineActivity.java          我的 + 设置 + 导出 CSV
│   ├── DebugActivity.java         联调面板（扫描/连接/填参数/日志）
│   ├── core/
│   │   ├── Protocol.java          ★ 协议常量，联调只改这个
│   │   ├── BleClient.java         GATT 连接、扫描、RPA 处理、状态码翻译
│   │   ├── TtpParser.java         回包解析
│   │   ├── SyncManager.java       同步调度、单会话锁、超时
│   │   ├── SyncService.java       前台服务、定时、失败退避、通知栏
│   │   ├── LogBus.java            调试日志总线
│   │   └── MockData.java          演示数据（联调后可删）
│   ├── data/
│   │   ├── OdoDb.java             SQLite 历史 + 周期统计
│   │   ├── OdoStore.java          最新快照 + 设置项
│   │   ├── TtpData.java           全量车况字段容器
│   │   └── TtpStore.java          车况快照存储
│   ├── ui/
│   │   ├── BasePage.java          二级页基类
│   │   └── RowBuilder.java        列表/开关/分段构建器
│   └── widget/
│       ├── OdoWidget.java         小部件渲染（只读缓存）
│       └── OdoWidgetProvider.java 小部件 Provider
└── res/                           布局、矢量图标、样式
docs/analysis/                     逆向参考产物
├── pp.txt                         Flutter 层全部字符串
├── blecontrol.json                原包 BLE 类结构 dump
├── AndroidManifest.decoded.xml    原包清单
└── asm_disassembly.zip            Flutter 反汇编
```

---

## 7. 联调步骤（唯一待办）

目标：拿到 5 个协议参数，填进 `core/Protocol.java`。

### 操作（到车边，约 5 分钟）

1. 唤醒车机：按一下启动键或插钥匙，让仪表盘亮起来（车机 BLE 休眠时不响应连接）。
2. 打开本项目 App，**长按车辆名**进入调试页（或 `adb shell am start -n com.yadea.odo/.DebugActivity`）。
3. 点「扫描全部」→ 等 12 秒 → 从列表选车（名字以 YD 开头）。
4. 点「连接」。日志会打印服务 UUID、特征 UUID、回包 hex。
5. 点「复制日志」，把日志发出来。

### 从日志提取并填入 Protocol.java

```java
SERVICE_UUID = "0000xxxx-...";   // 日志里 SVC 行
WRITE_UUID   = "0000yyyy-...";   // 属性含 W 的 CHR
NOTIFY_UUID  = "0000zzzz-...";   // 属性含 N 的 CHR
OFF_ODO   = 6;   // 回包 hex 里 ODO 的字节偏移（联调时对照真实值确定）
OFF_SOC   = 8;
OFF_RANGE = 10;
SCALE     = 10;  // 原始值/该数 = km
```

填完 `bash build_standalone.sh` 重新安装，演示数据自动被真实数据覆盖。

### 调试页临时注入演示数据

```bash
adb shell am start -n com.yadea.odo/.DebugActivity --ez mock true
```

---

## 8. 已知问题与风险

| 项 | 说明 | 处理 |
|---|---|---|
| 字段偏移未知 | ODO 在回包里的字节位置需实测 | 联调时对照真实值确定 |
| 控制指令未实现 | 灯光/驾驶页的开关目前只提示，未真正下发 TTP 配置指令 | 读取通了之后再做控制类 |
| 车机休眠不响应 | 连接超时 status=147 | 唤醒车机后重试，已做失败退避 |
| 雅迪 App 后台抢连 | 雅迪 App 持续扫描连接 | 联调时先划掉雅迪 App 后台 |
| 车型字段裁剪 | 298 字段是协议全集，实际车型只回一部分 | 解析时对缺失字段容错（已做） |
| exported=true | 二级页临时开放便于 adb 测试 | 正式版改回 false |

---

## 9. 约定

- 语言：代码注释和文档用简体中文。
- 不引入第三方库，保持包体 ~75 KB。
- 协议参数集中在 `Protocol.java`，不散落各处。
- 页面只读缓存数据，发起连接统一走 `SyncManager`。
- 每次改动后用 `build_standalone.sh` 验证能编译。

---

## 10. 联系人视角的下一步

接手人优先做第 7 节联调，拿到真实回包后：
1. 填 `Protocol.java` 参数，验证里程/电量显示正确。
2. 完善 `TtpParser`，把 298 字段尽量解析进 `TtpData`，各页面自动填充。
3. 实现控制类指令（灯光/驾驶），需要抓雅迪 App 下发指令的格式做对照。
4. 删除 `MockData.java` 与调试页的 mock 注入入口，二级页 exported 改回 false，出正式版。

---

## 11. MIUI 桌面小部件排查结论（重要，勿重复踩坑）

在小米 14 / HyperOS（Android 17）上，侧载 App 的桌面小部件无法添加，已定位确切原因：

| 途径 | 结果 | 根因 |
|---|---|---|
| 桌面小部件面板 | 不列第三方 App | HyperOS 展示层过滤（连商店安装的雅迪自带小部件用户也反馈找不到） |
| 长按 App 图标「添加小部件」 | 无此选项 | 同上 |
| requestPinAppWidget | API 返回 true，但确认框闪退 | `com.miui.home.launcher.AddItemActivity` 启动后 `SurfaceFlinger: sf.setBuffer but null`，4ms 崩退 —— **MIUI launcher 自身渲染 bug** |

已排除：不是代码问题（provider 系统层 `dumpsys appwidget` 显示 widgetCategory=1、initialLayout 正常、zombie=false）；不是侧载来源问题（商店安装的雅迪小部件同样不显示）；模拟器 Pixel 桌面能正常添加渲染。

结论：widget 代码正确且可移植（原生安卓可用）。在 HyperOS 上受限于系统策略 + launcher bug，侧载无法上桌面。真机替代方案是通知栏常驻（SyncService 已有通知，可扩展为大字显示里程）。

另注：MIUI 对 adb `input tap` 模拟点击有安全限制，adb 代点按钮常无效，联调时以用户手动操作为准。

---

## 12. 逆向产物索引

完整逆向分析见 `docs/REVERSE_ANALYSIS.md`。产物在 `docs/analysis/`：
- api_endpoints.txt（103 接口）、ble_fields.txt（TtpInfo 298 字段）、ble_commands.txt（指令）
- blecontrol.json（BLE 81 类方法签名）、pp.txt + objs.txt + asm_disassembly.zip（Flutter 反编译）
- AndroidManifest.decoded.xml、res/（strings/layout/colors/styles）、native_libs.txt、sdk_deps.txt
- raw/libapp.so、libflutter.so（可再分析）

原始 APK：~/Downloads/base.apk（230MB，未入仓库）。
