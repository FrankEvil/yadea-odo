# 雅迪里程（YadeaOdo）项目交接文档

## 车辆控制进展（2026-12-20）

**[A209 车辆设置全量协议核验与实现记录](docs/analysis/vehicle_settings_impl_20261220.md)**　已完成官方车辆模块源码与 12 月 18 日真车抓包 14 条指令帧的逐字节 SHA-256 双重核验，现已开放 `A209 / Z110109`（协议 `2.26`、软件 `1.9`）上的 **10 项车辆设置**，保留数据无损覆盖安装至小米 14，待车主在车旁实车验收。

| 功能 | 进度 | 记录 |
|---|---|---|
| 六项快捷控车 | 车主已实车验证 | [车主验证记录](docs/analysis/settings_evidence_20261217.md) |
| 自动大灯、三档车辆音量、仪表校时 | 已接入并安装到小米 14，待实车验收。手动校时保留，连车自动校时默认关闭 | [大灯](docs/analysis/settings_evidence_20261217.md#自动大灯) · [音量](docs/analysis/settings_observations_20261218.md#第二轮核对发送记录) · [校时](docs/analysis/settings_observations_20261218.md#本应用的连车自动校时) |
| TCS、报警音、设防模式、节能长续航、助力推行、陡坡缓降、坡道驻停（共 7 项） | 已完成官方源码与 12-18 实车抓包 14 帧 1:1 核验并接入（TCS 与节能长续航均为 `0=开、1=关`，`onOffStatus` 补齐 `0..7` 开机 / `8..16` 关机全区间）；车辆设置页已重构为方案 C 无头卡直达 + 品牌柔橙底 2×3 磁贴 + 原生分段直选（一点即发，仅关闭 TCS 保留防滑确认），已装入小米 14 待实车验收 | [全量核验与实现记录](docs/analysis/vehicle_settings_impl_20261220.md) · [UI 原型](docs/vehicle_settings_prototype.html) · [早期调查](docs/analysis/tcs_handover_20261220.md) |
| 密码解锁、离车定时关机（共 2 项） | 保持安全只读（密码解锁强耦合雅迪云端校验；离车定时关机含多条云端配置分支且无本车写入样本） | [只读边界说明](docs/analysis/vehicle_settings_impl_20261220.md#3-两项保持只读设置的依据) |

---

## 1. 项目概述与目标车辆

- **项目定位**：纯原生 Java Android 应用（零第三方依赖，`minSdk 26 / targetSdk 34`，JDK 8，当前 APK 约 `262 KB`）。通过纯本地 BLE 与雅迪车机通信，提供车况实时采集、本地离线控车、电量与能耗可视化、4 态事件驱动息屏同步、纯原生停车位记忆与骑行轨迹分析，以及 7 款桌面小部件。无需雅迪账号或云端服务。
- **目标实测车辆画像**：
  - 车型：雅迪 **G26II-M 纯蓝牙款**（用户自定义名称「电马儿」）
  - 硬件/固件：型号 `A209`、固件 `Z110109`、硬件 `I-808`、协议 `2.26`、车机软件 `1.9`、模组 `blector`
  - **关键硬件事实**：本车无 4G/GPS 模组（官方 App 的定位同样依赖手机在蓝牙连车时顺手记录）。
- **已验证测试机**：小米 14（HyperOS，实测屏幕宽度约 `393dp`，无线调试已配通，电池无限制白名单与精确闹钟均已授权）。

---

## 2. 截至 2026-12-15 的已完成工作全景

### 2.1 BLE 协议与本地控车闭环
- **纯本地离线握手（彻底解决久置无响应需官方 App 唤醒的问题）**：
  - 服务 A（`e7810b92-73ae-499d-8c15-faa9aef0c3f2`）：读取 14 字节随机挑战（`bef8e7e0`）→ 判定协议版 1 且 `randKey[13]=0x07`（`bit3=0` 不要求云端 Token）→ 本地计算握手帧写入并等待 `5A 96 00` 应答（`bef8e7e1`）。
  - 服务 B（`e7810bd2-73ae-499d-8c15-faa9aef0c3f2`）：通过写入特征 `bef8e821` 发送 37 字节 `3E` 指令，通过通知特征 `bef8e820` 接收 177 字节 `YD 2A ... KJ` 车况帧。
- **车况全量解析（`TtpParser` / `StatusPackets` / `YdFrameDecoder`）**：
  - 完整解析总里程、单次里程、实测电量（`>200` 视为缺失，缺失时历史与 CSV 严格留空，UI 仅在显式标注「上次」时回显旧电量）、整 `km/h` 车速（针对 `1A 02 09 01` 固件帧按整 km/h 读取，并兼容修正旧数据导出）、开关机/驻车/寻车/钥匙/安防/驾驶/灯光等 38 项实车有效状态与配置。
  - 本车未上报的 18 项扩展字段（电压/电流/电池温度/故障码等，车机固定返回 `FF/FFFF`）在「车辆」页默认折叠；若换用高配车型上报有效值时会自动浮现。
- **3E 控车通道**：
  - 已实现 `开机 / 关机 / 锁车 / 解锁 / 寻车 / 开座垫 / 状态查询` 全套 37 字节 `3E` 指令（`Protocol.toYd3E` 兼容旧 3 字节入口）。
  - 车主已确认开机、关机、锁车、解锁、寻车和开座垫正常。

### 2.2 4 态事件驱动后台与息屏同步（`SyncService` / `SyncAlarmReceiver`）
- **息屏保活与精准调度**：采用 `AlarmManager.setExactAndAllowWhileIdle` + `SyncAlarmReceiver`，仅在蓝牙会话执行期间短暂持有 `PARTIAL_WAKE_LOCK`（最长兜底 25 秒，结束立即释放）。
- **蓝牙硬件广播零耗电驱动**：注册 `ACL_CONNECTED` / `ACL_DISCONNECTED`（带 8 秒自身短连回声过滤，防止主动 `gatt.close()` 误触发离车休眠）。
- **4 态智能频率切换（`OdoStore.smartDelaySec`）**：
  1. **开机高频**：已开机且在线（容忍 1 次偶发失败）→ 默认 **30 秒**（可在「我的」页选 30/60/120 秒）。
  2. **驻车守候**：刚走近连车（`ACL_CONNECTED`）但暂未开机 → 前 5 分钟每 **20 秒**轻探，捕获延迟拧钥匙/物理开机。
  3. **关机值守**：超过守候窗仍关机 → 回落常规低频（15/30/60 分钟）。
  4. **离车休眠**：蓝牙真正断开或连续 ≥2 次连接超时 → 秒停高频并退避至 60/120 分钟。
- **通道冲突容错 & 控车补刷**：
  - 遇 `status=133 / 8 / 19`、写失败或瞬断（如与小米车钥匙/官方 App 撞车），不误计离车退避，自动错峰 4 秒 / 8 秒重试最多 2 次。
  - 开机 3E 成功后立刻切入高频，并在 2.5s / 5.5s / 8.5s 最多补刷 3 次直至读到实测电量；关机/锁车后 2 秒确认关机并停高频。

### 2.3 App UI 与数据可视化（4 同级 Tab + 全响应式布局）
- **首页「概览」（3 卡一屏，零硬编码响应式）**：
  - **核心车况大卡**：顶部按 `52% : 48%` `layout_weight` 比例分配（总里程原生 `autoSizeText 26~36sp` 适配 360dp~430dp 屏宽；`↗ 今日 +xx km` 与 `低电量` 同行不换行；48dp 彩色电量圆环 + 续航点击直达电量曲线）。
  - **车图原地翻转迷你地图（含方案 A 空态处理）**：
    - 有停车位：右下角亮蓝线性 `地图` 角标，点击原地翻出高德浅灰真实路网 + 蓝底「车」标 + 右上角纯文字 `车图`（点按钮或地图空白均翻回）+ 底部 `轨迹` / `导航 ↗`。
    - 无停车位（方案 A）：右下角柔和灰 `地图` 角标，点击同样可顺畅翻面，展示淡灰柔和示意底图（**不画虚假蓝点「车」标**）+ 居中「暂无停车位 / 连车后自动记录」+ 右上角 `车图` + 底部 `连车同步`（未授定位时为 `开启定位`）。
    - 长按车图支持自定义替换爱车图片（`BikeImageStore`）。
  - **1 排 4 列一体指标条**：浅灰蓝 `#EEF3F9` 承托 `本次 | 车速 | 本周 | 本月`（去掉了与顶部重复的总里程/今日/续航）。
  - **底栏全宽位置条**：极细线性图标 + 停车地址与时间紧贴展示 + `轨迹 ›` + `导航 ↗`（无车位时显示「靠近车辆连接后自动记录停车位 · 连车同步 ›」）。
  - 下方依次为「快捷控车」（2 大主控 + 4 小常用）与「当前配置速览」。
- **「车辆」页**：全量真车已解析状态分组展示，未上报字段默认折叠，提供「重新读取硬件信息」入口。
- **「记录」页**：
  - 3 种图表切换（`ChartViews`、`EnergyMonitor`）包括电量-总里程曲线、能耗监控（按行程、充电周期、电量区间查看）和每日里程柱图。
  - 下方提供 **`行程 | 明细`** 分段切换：明细支持合并连续静止记录与分页加载；行程页自动展示切分后的骑行卡片与 `64×54dp` 迷你轨迹缩略图（点击进全屏轨迹详情）。
- **「我的」页**：自定义车名与爱车图片、可视化桌面小部件选择器、自动同步/高频间隔/退避/通知栏开关、停车定位开关与前台/后台位置权限引导、小米电池白名单与精确闹钟一键跳转、CSV 导出、清空历史、调试面板入口。
- **全应用统一悬浮底部抽屉（`YdSheet`）**：全项目 22 处弹窗已彻底告别原生旧式 `AlertDialog`，统一采用 HyperOS 风格悬浮底部抽屉（`26dp` 大圆角、微章图标、柔橙胶囊单选、带一键清空的圆角输入框、结构化键值详情卡以及小部件 16 项分组图标网格面板，全量原型见 [dialog_redesign_prototype.html](docs/dialog_redesign_prototype.html)）。

### 2.4 纯原生零耗电停车定位与骑行轨迹
- **定位强关联车辆铁律**：严禁在未连车时把手机当前位置冒充成停车位置。仅在 4 个真实连车时刻记车位（BLE 同步成功、车控成功、`ACL_CONNECTED / ACL_DISCONNECTED`、开机高频骑行位移 `≥25m` 被动打点）；`OdoStore` 已通过 `PARK_LOC_VER = 2` 自动过滤早先误录的工位定位。
- **数据库无损升级（`OdoDb VER = 1 → 2`）**：完整保留全部历史 `snapshot` 记录，新增 `track_point`（轨迹点）与 `place_cache`（50m 网格地名缓存）两表。
- **纯原生实现栈**：
  - `CoordTransform`：WGS-84 → GCJ-02 纠偏、Haversine 距离、Web Mercator 瓦片坐标、50m 网格键。
  - `LocationTracker`：基于系统 `LocationManager`（Android 12+ 优先采用系统低功耗融合源 `fused`，单点抓车位去除了室内 8 秒纯卫星盲搜；驻车原地里程未变跳过重复定位），支持三档模式（完整骑行轨迹 / 仅记停车位 / 关闭）；完整轨迹档下开机原地连续静止满 90 秒自动暂停硬件 GNSS（路口等红灯 <90 秒不断星），关机/断连秒停 GPS 并固化最终停车位；系统 `Geocoder` 反编码并写入 `place_cache`；通过 `geo:` 协议一键唤起高德/百度步行导航。
  - `TileMapLoader`：拉取高德极简浅灰中文路网静态瓦片（`webrd01~04.is.autonavi.com`，GCJ-02 零偏移），内存 `LruCache(48)` + 磁盘 `cacheDir/map_tiles(80)` 二级缓存，离线/弱网静默降级至 Canvas 示意路网。
  - `TripAnalyzer` + `TrackDetailActivity`：基于物理均速（`≥5 km/h` 连续骑行不误切）、静驻 `≥10 分钟`、充电 `+5%` 自动切分行程（兼容无 GPS 老数据）；全屏轨迹支持「车速热力」与「掉电节点标注」双视角、节点点选浮条、起终点 300m 内同路线能耗同比。

### 2.5 桌面小部件的七种布局与三种配色

- 从「我的 → 桌面与数据 → 添加桌面小部件」进入 `WidgetPickerActivity`。点配色立即应用到全部已添加的桌面实例，点卡片只选布局。未上架版本从应用内点「直接添加到桌面」，通过 `requestPinAppWidget` 发起系统确认，失败时在应用内重试。日志中 `WIDGET` 的请求受理与添加成功分开记录。
- 4×2 有 A 里程圆环、B 电量横条、C 大字续航、D 深色仪表。透明定位行统一在顶部。2×3 有 E 四键控车、F 大图车况，定位行在车图下。点定位行刷新，G 迷你方卡用右上角刷新键。
- `WidgetTheme` 与 `WidgetAction` 均保存在本地 SharedPreferences `widget_appearance` 中：`theme` 为 `trip`（默认通勤橙）、`range`（续航蓝）或 `ink`（石墨黑）；`control_slots` 支持车主自由选配底部 4 个按钮（覆盖 6 项控车 + 10 项车辆设置共 16 项，默认 `开机/锁车/座垫/寻车`，开关类开启时自动点亮主题高亮色，音量动态显示档位），并带独立的「桌面关闭 TCS 时弹窗确认」开关（`WidgetConfirmActivity`）。桌面与应用内预览共用 `OdoWidget.render`，桌面设置点击由 `SyncService` + `WidgetSettingChange` 执行零速检查与连续双帧回读确认。
- 回归检查覆盖停车、骑行和低电量。逐一切换三套配色，检查七款预览与已有实例的数字、车控栏、定位行和刷新反馈。重开应用确认配色保持。配色切换无需连接车辆。

#### 记录页的能耗与续航（2026-12-17）

- 「记录 → 能耗监控」默认按充电周期显示。近 7 天、近 30 天、全部按结束时间筛选。均值为有效总里程 ÷ 总掉电百分点 × 10，表示每 10% 电能行驶的公里数。绿色表示达到或高于均值，橙色表示低于均值，灰色表示暂无有效数据。行程和周期图显示最新 6 条，下方可翻看明细，均值涵盖筛选范围内所有有效记录。
- 「按行程」通过 `TripAnalyzer` 结合 `snapshot` 和 `track_point` 切分。开关机快照缺电量时，只在本段内取最靠近首尾的车机实测值。每端允许相差最多 60 秒、0.1 km，实测区间至少 0.3 km 且覆盖全程 90% 以上。保留完整行程时间和里程，按实测区间显示耗电，不使用 GPS 缓存或下一次开机的电量。净掉电至少 2 个百分点且折算里程合理才计入均值，行程均值与同路线对比均按实测区间的总里程和总掉电计算。
- 「按充电周期」由 `ChargeCycle` 读取 `OdoDb.chargeSamples()` 返回的升序快照。相邻回升或停车期间累计回升至少 5 个百分点时识别为充电，连续充电合并。自实测峰值至下次充电前或最新记录，包含停车损耗。至少 1 km、掉电 5 个百分点且折算值合理才计入均值。
- 「按电量区间」由 `SocBands` 复用充电识别，分 100%→90% 至 10%→0% 共十档。只统计同一次放电内两端都有实测读数的完整区间，缺测不插值。点一档可查看每次的起止时间、里程、次数和平均值。总均值按完整区间次数计算。
- 首页和桌面小部件沿用 `EnergyStats.summarize` 估算续航。统计完全在本地完成，无需迁移原始数据。
- 行程回归用 `bash tools/track_test/run.sh`，充电周期和电量区间用 `bash tools/energy_test/run.sh`，续航与同步用 `bash tools/sync_test/run.sh`。

### 2.6 2026-12-15 晚 5 项体验修复（已装真机）
1. **本次/今日里程交换**：概览总里程下方胶囊改「↗ 本次 x.x km」，4 列指标条首格改「今日」；5 款小部件 `wDelta` 统一改「本次 x.x」（2×3 不带 km 防截断，mini 副文改「本次 x.x」）；总原型同步。
2. **电量颜色只受电量控制**：`SocRingView.colorFor(soc, cached)` 不再因 cached 变灰（>=40 绿 / 20~39 橙 / <20 红，未知才灰）；小部件低电量文字色与「低电量」胶囊不再受 cached 影响。
3. **关机状态识别**：新增 `TtpData.markPowerOff()`；关机指令成功、ACL 断开、连续 2 次同步失败时把 `onOffStatus` 置「已关机」并按 `offMode` 置「设防落锁 / 已关机 / 撤防」，不再停留「已开机 · 行驶中」；widget 关机文案按 offMode 区分设防/不设防。
4. **手动关机前先同步**：`SyncService.doCommand` 对 0x0E 先 `SyncManager.sync` 一次（成功与否都继续），回调里再 `sendCommandNow` 下发 3E 关机。
5. **定位精度**：`MiniMapView` 瓦片中心与 43% 蓝点对齐（原偏约 57m）；`LocationTracker.requestSingleFix` 改 GPS 优先、超时再网络兜底；`bestLastKnown` 都新鲜时按精度择优；30 分钟内明显更粗的定位不覆盖已有高精度车位（修掉 30m 网络定位覆盖 5m GPS 车位）。
6. **回归**：`sync_test` 新增 3 条断言（电量颜色只受电量控制、关机状态改写），4 套脚本仍全绿。

### 2.7 2026-12-15 深夜：小部件适配 + 高德定位接入
1. **小部件适配（原稿已确认后落地）**：
   - `4×2 圆环`：`wDelta`（本次）与 `wRange`（续航）从同行改为上下两行；`wRefresh` 地址胶囊从 56% 左列移到**整卡宽独立一行**，`maxWidth` 116→220dp。
   - `4×2 横条`：地址胶囊同样移到整卡宽一行。
   - `2×2 迷你`：`wSub` 改「本次 x.x · ~xxkm」并加 `ellipsize`；新增 `wLocRow`（`wLocIconMini` + `wLoc`）第二行显示停车位。
   - `2×3 两款`：有车位时胶囊只显示**路名**（`compactPlace` 去掉门牌号）并隐藏时间，避免路名被截断。
   - 预览 `bindPreview` 同步；总原型 `yadea_ui_prototype.html` 已按真机宽度（4 列 319px / 2×2 159px）重渲染并验证 360/393/430dp 三档零截断。
2. **地址「乱码」根因 = 坐标系错配**：库里存的是 GCJ-02，但 `LocationTracker.reverseGeocodeSync` 直接把它喂给系统 `Geocoder`（只认 WGS-84），偏移约 **367m**，于是取到隔壁路名/无关 POI。新增 `CoordTransform.gcj02ToWgs84()`（迭代逼近，往返误差 <0.02m），反编码前先转回 WGS-84。
3. **地名缓存重建**：`OdoStore.ensurePlaceCacheVersion()` + `OdoDb.clearPlaceCache()`，`place_ver` 1→2 一次性清空按错坐标取到的旧地名。
4. **App 与小部件地名统一**：新增 `OdoStore.parkLabel()`，首页位置条与 `verifiedParkShort` 共用同一份文本（此前 App 用 `parkFull`、小部件用 `parkShort`，同一点显示成两个地方）。
5. **高德定位 SDK 接入**（`com.amap.api:location:11.3.101`）：
   - 新增 `core/AmapLocator.java`：一次高精度单点定位，**直接返回 GCJ-02 坐标 + 高德自带地址/POI**，不再做任何坐标转换、也不再走系统 Geocoder。
   - `LocationTracker.requestSingleFix` 改为**高德优先 → 系统 GPS → 网络**三级；高德结果走 `saveAnchorFix`，系统结果走 `saveAnchorLocation`，两者共用 `acceptAccuracy` 精度守卫。
   - 降级：无 Key / 隐私未同意 / 初始化失败 / 超时 12s 全部静默回退系统定位，绝不崩或卡住同步。
   - 构建：`app/libs/amap-location-11.3.101.jar` + `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libapssdk.so` + `app/src/main/assets/model/GDRF/*`；`build_standalone.sh` 已支持第三方 jar、`lib/<abi>/` 原生库与 assets 打包。
   - Manifest 补 `ACCESS_WIFI_STATE`/`CHANGE_WIFI_STATE`、`com.amap.api.location.APSService`、`com.amap.api.v2.apikey` meta-data（值取 `@string/amap_key`）。
6. **官方 Key 不能复用（已实测证伪）**：`docs/analysis/AndroidManifest.decoded.xml` 里确实逆向到了官方 `com.amap.api.v2.apikey`（32 位），但高德 Key 绑定的是「包名 + 签名 SHA1」二元组，官方是 `com.yadea.smartmoto` + 雅迪签名，我们用 `com.yadea.odo` + debug 签名调用会直接被拒：
   ```
   auth fail:INVALID_USER_SCODE#SHA1AndPackage#<DEBUG_CERT_SHA1>:com.yadea.odo
   ```
   所以必须自己申请 Key。**两个签名都要在高德控制台登记**（同一应用下可绑多个 SHA1，可用 `keytool -list -v -keystore <jks>` 查看本机证书指纹）：

   | 用途 | 构建命令 | 产物 | 包名 | 签名 SHA1 |
   |---|---|---|---|---|
   | 本地联调 | `bash build_standalone.sh` | `YadeaOdo.apk` | `com.yadea.odo` | `<DEBUG_CERT_SHA1>` |
   | 正式发版 | `SIGN=release bash build_standalone.sh` | `YadeaOdo-release.apk` | `com.yadea.odo` | `<RELEASE_CERT_SHA1>` |

   申请后在项目根目录本地 `local.properties`（已被 `.gitignore` 忽略）中配置 `AMAP_KEY=你的Key`（或导出环境变量 `AMAP_KEY`），执行构建时会自动注入，无需改动受控源码 `res/values/strings.xml`。未配置时 `AmapLocator.available()` 返回 false，整条高德链路跳过，行为与之前完全一致。
7. **正式签名**：`release.jks`（别名 `odo`，构建时通过环境变量 `RELEASE_STORE_PASS` 传入密钥库口令）由 `tools/make_release_keystore.sh` 生成（幂等，不覆盖已有），有效期 30 年。**该文件一旦丢失，已发布版本无法覆盖升级，务必本地备份；已加入 `.gitignore` 不入库。**
8. **debug/release 签名不能互相覆盖安装**（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`）。换签名前先备份数据：
   ```bash
   adb exec-out run-as com.yadea.odo tar -cf - databases shared_prefs files > appdata.tar
   adb uninstall com.yadea.odo   # 卸载会清数据，务必先备份
   adb install YadeaOdo-release.apk
   adb push appdata.tar /sdcard/ && adb shell run-as com.yadea.odo tar -xf /sdcard/appdata.tar
   ```
7. **回归**：`track_test` 新增 3 条断言（GCJ 逆变换往返 <1m、与正向偏移一致、误用坐标系偏移 >300m），共 25 checks；4 套脚本全绿。

### 2.8 TTP 2A 帧位域全量逆向（2026-12-15 深夜）

从 `_archive/dexdump_20261214/jadx52_blecontrol/ej6.java`（官方 `TtpParseUtils` 反编译）把 `ej6.z(byte[])` 的全部赋值语句解析完，产出 **288 个字段**的完整位域表：

- 文档：[docs/analysis/ttp_full_bitfield_20261215.md](docs/analysis/ttp_full_bitfield_20261215.md)（全表 + 缺口清单）
- 提取要点：必须同时处理**局部变量中转**（`fH2 = H(bArr,40,41)` 再 `ttpInfo.busbarVoltage = fH2`）和 **`wk` 常量展开**（300 个常量，如 `wk.J1`=136），否则会漏掉里程/车速/电压/经纬度等全部主干字段。
- 取位方法语义：`l`=1 位、`G`=2 位、`C`=3 位、`d`=4 位、`c`=5 位、`B`=6 位（均为「全 1 判无效」）；`m`=1 字节、`q`=1 字节（`==255` 无效）、`p`=1 字节 HEX；`H`=2 字节、`D`=3 字节、`e`=4 字节、`J`=2 字节但字节对调。
- TCS 工作模式和自定义驾驶配置分开上报。请先看[本车实测结论与适用范围](docs/analysis/tcs_handover_20261220.md)。以下 Scooter 历史分析未获得 A209 适用证据，不接入本车。
- **关键发现 2：车机 GPS 坐标**。`longitude` = off 56~59、`latitude` = off 60~63，均 32 位，换算 `v/1800000.0 - 180.0`（经度）/ `- 90.0`（纬度）。本车无 GPS 模组，实测该区间固定 `FF FF FF FF`。
- **关键发现 3：故障码双协议**。`faultCodeAmount` = off 89 bit 0 宽 5；`==242`（off 90）走 V1（8×16 位 @ 91,93,95,97,99,101,103,105，用 `J()` 字节对调），否则走 V2（16×8 位 @ 91~106）。项目现有实现与此一致。
- 本次已接入代码：`gpsLat` / `gpsLng`（无效不写）、`customizeTcs`。其余 186 项列在文档缺口清单里，按需增补。
- 官方连车时出现过一条载荷为 48 字节的帧，具体用途未确认。

### 2.9 Scooter 指令研究记录（2026-12-16，未证实适配 A209）

SDK 的 Scooter 分支包含以下常量。未找到 A209 设置页调用这一分支的直接证据。

```
SCOOTER_COMMAND_SETTING_TCS_OPEN  = {90, 33, 6, 6, 2, 0, 255}
SCOOTER_COMMAND_SETTING_TCS_CLOSE = {90, 33, 6, 6, 2, 1, 255}
```

格式：`{90, 命令组, startSite, endSite, 字节数, 值...}`。构造链（`CrcUtils`）：

1. 每个值转两位 hex 拼接
2. `CRC16-XMODEM`（poly 0x1021 / init 0）追加 2 字节 —— 已用标准向量 `"123456789" -> 0x31C3` 验证
3. 加密版 `getData` 再按 `byte[i] ^ (10 + i)` 混淆；非加密版 `getDataNoDencry` 直接输出

Scooter 常量计算样例（未在本车确认）

| 动作 | 明文 | 加密 |
|---|---|---|
| TCS 开 | `5A 21 06 06 02 00 FF F3 FD` | `50 2A 0A 0B 0C 0F EF E2 EF` |
| TCS 关 | `5A 21 06 06 02 01 FF C0 CC` | `50 2A 0A 0B 0C 0E EF D1 DE` |

旧记录中的调用示意仅供追溯。相同服务允许多种指令，无法由此确定生成器和命令编号。

```java
s0(bleDevice, vendorVersion == 1 ? "e7810bd2-..." : "e7810b82-...",
   ..., generateBleCommand(36 /*TCS开*/ 或 37 /*TCS关*/, -1), ...)
```

**全部 42 条指令**（锁车/解锁/档位/巡航/能量回收三档/单位切换/大灯/蓝牙连车/三路 OTA/工厂复位）连同每条的明文帧与加密帧见 [docs/analysis/official_scooter_commands_20261216.md](docs/analysis/official_scooter_commands_20261216.md)。

工程落地：

- `core/ConfigFrames.java`：算法与官方 1:1 对齐，`build(values, encrypt)` 生成帧
- 旧 `ConfigTestActivity` 已移出清单。当前入口为「车辆 → 车辆设置」，离线演示只修改内存。
- `tools/config_test/run.sh`：10 项回归校验（CRC 标准向量 + 4 条指令的明文/加密帧逐字节比对），全绿
- A209 / Z110109 的自动大灯、车辆音量和一次性仪表校时复用现有车况通道。用户确认后先检查本次连接的车型、固件、握手、车速及设置读数，连续两次收到目标状态后才确认。见[大灯及校时](docs/analysis/settings_evidence_20261217.md)与[车辆音量](docs/analysis/settings_observations_20261218.md#第二轮核对发送记录)。

---

### 2.10 七款桌面小部件与近车同步修复（2026-12-17）

- 「我的 → 添加到桌面小部件（选样式）」可预览并单独添加 A 里程圆环、B 电量横条、C 暖白续航、D 深色仪表、E 四键控车、F 大图车况、G 迷你方卡。七款分别注册系统 Provider，沿用原五款的组件名和编号。确认稿见 [交互预览](docs/yadea_ui_prototype.html)，实装样式见 [Android 示例截图](docs/widgets_android_20261217.png)。
- 4×2 使用顶部透明定位行，2×3 使用车图下方透明定位行。点击该行刷新，G 点右上角刷新。预览不绑定车辆操作。桌面操作通过私有 `OdoWidgetProvider.ActionReceiver` 处理，升级后由 `SyncAlarmReceiver` 刷新已有卡片，并按原有开关恢复自动同步。
- 首次外部车辆蓝牙连接后，`AclStartupGuard` 在 30 秒内保留 3.5 秒快刷及后续调度，重复广播不延长窗口。已用早上 8 次断开的偏移量回放，实车启动仍待验证。回归命令为 `bash tools/sync_test/run.sh`。
- `YadeaOdo-widgets.apk` 已覆盖安装到小米 14，核对了安装包、原有两个组件实例、`odo.db` 和前台同步服务。未在真车执行控车测试。

## 3. 系统架构与代码地图

```text
表现层  MainActivity（4 同级 Tab，TabsRenderer 驱动）
        ├── TrackDetailActivity（全屏双热力骑行轨迹 + 导航）
        ├── WidgetPickerActivity（5 款小部件可视化预览与添加）
        ├── DebugActivity（BLE 扫描/手工参数/原始日志面板）
        ├── 6 个二级兼容页（Battery/Drive/Fault/History/Light/Mine/Status）
        └── 5 个 AppWidgetProvider + OdoWidget（只读本地快照 + 原地四段反馈）
   │
业务层  SyncManager（全局单会话锁 / 超时 / 落库 / 触发连车定位锚点）
        SyncService（前台服务 / 4 态智能调度 / ACL 广播 / 冲突重试 / 控车补刷）
        SyncAlarmReceiver（息屏精确闹钟唤醒桥梁）
        LocationTracker（零静态耗电定位 / 25m 骑行打点 / 地名缓存 / 导航拉起）
        TripAnalyzer / EnergyStats（行程自动切分 / 同路线对比 / 能耗曲线）
        TileMapLoader / CoordTransform（静态瓦片二级缓存 / GCJ-02 纠偏）
   │
协议层  BleClient（GATT 连接 / 服务 A 本地握手 / 服务 B 订阅收发 / 设备信息读取）
        Protocol（双服务 UUID / 3E 指令 / 2A 偏移与握手常量）
        StatusPackets / YdFrameDecoder / TtpParser / DeviceInfoCodec
   │
数据层  OdoDb（SQLite v2：snapshot + track_point + place_cache）
        OdoStore（SharedPreferences：最新快照 / 调度配置 / v2 停车位置）
        TtpStore / TtpData / DeviceInfo / BikeImageStore
```

### 核心文件目录速查
```text
app/src/main/
├── AndroidManifest.xml                   权限、Activity、SyncService(connectedDevice)、5 款小部件注册
├── java/com/yadea/odo/
│   ├── MainActivity.java                 主入口与 4 Tab 交互宿主
│   ├── TrackDetailActivity.java          全屏轨迹详情页（车速热力 / 掉电节点 / 同比 / 导航）
│   ├── WidgetPickerActivity.java         小部件样式可视化选择与引导添加
│   ├── DebugActivity.java                联调面板（★正式发版前需将 Manifest exported 改回 false）
│   ├── core/
│   │   ├── Protocol.java                 ★ 协议常量、服务 A/B UUID、3E 指令与本地握手
│   │   ├── BleClient.java                GATT 短连状态机、握手、分包与设备信息读取
│   │   ├── SyncManager.java              单会话锁、超时、落库与连车定位触发
│   │   ├── SyncService.java              4 态智能调度、ACL 广播、息屏精确闹钟、控车补刷
│   │   ├── SyncAlarmReceiver.java        精确闹钟唤醒广播接收器
│   │   ├── StatusPackets.java            按通道源聚合通知、优选实测电量、历史回放
│   │   ├── YdFrameDecoder.java           177 字节 YD 流式组帧与坏帧恢复
│   │   ├── TtpParser.java                2A 车况快照 + 38 项扩展字段解析
│   │   ├── DeviceInfoCodec.java          标准 0x180A 设备信息服务解码
│   │   ├── EnergyStats.java              电量曲线抽稀、分段/多周期能耗、续航估算
│   │   ├── CoordTransform.java           WGS-84 → GCJ-02、Haversine、瓦片坐标、50m 网格
│   │   ├── LocationTracker.java          纯原生定位、位移 >=25m 打点、Geocoder 缓存、外部导航
│   │   ├── TileMapLoader.java            高德浅灰路网瓦片内存+磁盘二级缓存
│   │   ├── TripAnalyzer.java             骑行行程自动切分、掉电融合、300m 同路线同比
│   │   └── LogBus.java                   内存 + 文件滚动日志总线
│   ├── data/
│   │   ├── OdoDb.java                    SQLite v2（snapshot / track_point / place_cache）
│   │   ├── OdoStore.java                 快照缓存、调度配置、v2 校验停车位置
│   │   ├── TtpStore.java / TtpData.java  最近一帧全量车况字段存储
│   │   ├── DeviceInfo.java               车机 9 项硬件信息持久化
│   │   └── BikeImageStore.java           自定义爱车图片加载与缩放存储
│   ├── ui/
│   │   ├── TabsRenderer.java             4 个 Tab 主界面渲染（含首页 52:48 与方案 A 空态翻转）
│   │   ├── MiniMapView.java              首页迷你路网图（含空态无蓝点）+ 行程 64×54dp 缩略图
│   │   ├── TrackMapView.java             全屏双热力可点选轨迹地图视图
│   │   ├── ChartViews.java               电量-里程折线 / 能耗监控 / 每日里程柱图
│   │   ├── SocRingView.java              彩色电量圆环自定义 View
│   │   └── SnapshotUi.java               快照状态展示与缓存电量辅助
│   └── widget/
│       ├── OdoWidget.java                5 款小部件统一 RemoteViews 渲染与原地四段反馈
│       └── Odo*WidgetProvider.java       5 个小部件 Provider（Ring/Bar/Mini/Tall/Poster）
└── res/
    ├── drawable/ic_pin_blue.xml & ic_pin_slate.xml  极细线性定位图标（替代系统 Emoji）
    ├── drawable-nodpi/ic_bike_g26.webp              透明底 G26II-M 车图
    ├── layout/widget_{odo,bar,mini,tall,poster}.xml 5 款响应式小部件布局
    └── xml/widget_{odo,bar,mini,tall,poster}_info.xml

tools/
├── track_test/run.sh                     行程切分、坐标纠偏与同路线同比单测（22 checks）
├── ble_uuid_test/run.sh                  BLE 服务与特征自动选择单测
├── ttp_test/run.sh                       YD 2A 帧、扩展字段与设备信息解析单测
└── sync_test/run.sh                      分包回放、电量隔离、4 态调度、能耗与精简明细单测
```

---

## 4. 构建、回归测试与真机安装

工程路径：`<项目根目录>/yadea-odo`\
环境依赖：Homebrew OpenJDK（`/opt/homebrew/opt/openjdk/bin`）+ Android SDK（`/opt/homebrew/share/android-commandlinetools`，`build-tools 35.0.0` + `android-34`）。

### 4.1 运行全部 7 套 Java 与 Python 本地回归测试
```bash
export PATH="/opt/homebrew/opt/openjdk/bin:$PATH"
for s in ttp_test ble_uuid_test track_test energy_test config_test sync_test settings_flow_test; do
  bash "tools/$s/run.sh"
done
python3 -B -m unittest discover -s tools/hci_parse -p 'test_*.py'
```
> 截至 2026-12-20 全部 7 套 Java 测试与 Python 解析自测均 100% 通过（含新增 7 项车辆设置的 806 项断言）。

### 4.2 编译与无损覆盖安装
```bash
export PATH="/opt/homebrew/opt/openjdk/bin:$PATH"
bash build_standalone.sh           # 生成 ./YadeaOdo.apk（约 262 KB）

# 无损覆盖安装（严禁卸载，避免丢失手机上已有 odo.db 历史记录与车辆绑定）
/opt/homebrew/share/android-commandlinetools/platform-tools/adb install -r YadeaOdo.apk
```

---

## 5. 开发约定、交互原型与防踩坑纪律（接手必读）

1. **先方案 + 统一总原型预览，再改 Android 代码**：
   - 任何 UI、布局或交互调整，**必须先给方案并更新唯一总原型** [docs/yadea_ui_prototype.html](docs/yadea_ui_prototype.html) 供用户确认（严禁另建零散 HTML），确认后再同步修改 Android 源码。
   - 总原型已支持顶部切换 `360dp / 393dp 小米14 / 430dp` 屏宽、App/小部件双模式及有车位/无车位态，且与当前真机代码 1:1 对齐。
2. **零硬编码全响应式布局**：
   - 首页大卡（`52:48`）与 `4×2` 小部件（`56:44`）统一使用 `layout_weight` 与 `autoSizeText`，**严禁写死固定 `dp` 宽度适配单一机型**。
3. **定位严格强关联车辆**：
   - 严禁在权限授予回调、定位开关切换或未连车点击时抓取手机当前位置写入停车位。
4. **Android 14 前台服务安全底线**：
   - `SyncService` 保持 `foregroundServiceType="connectedDevice"`，**切勿盲目叠加 `|location`**，避免用户尚未授予位置权限时启动同步服务直接崩溃；后台骑行打点依赖系统 `ACCESS_BACKGROUND_LOCATION` 权限，未授时静默降级不影响 BLE 同步。
5. **禁用丑陋跨平台系统 Emoji**：
   - 严禁使用 `📍`（HyperOS 渲染为大红针）和 `↩`（macOS 渲染为蓝灰方块），统一使用 `ic_pin_blue.xml` / `ic_pin_slate.xml` 矢量图标或纯文字。
6. **已验证放弃的设计（请勿重复）**：
   - 放弃在首页增加独立厚定位卡片（会把下方卡片挤出首屏，且纯蓝牙车日常通勤车位变化低）；
   - 放弃桌面小部件点击车图翻转地图（桌面易误触且交互冗余）；
   - 放弃在 `2×3` 小部件车图底沿叠加第二条白色位置胶囊（真机实拍杂乱叠罗汉）。
7. **语言与安全规范**：
   - 全流程（思考、回复、文档、代码注释）使用简体中文；代码标识符、API、协议十六进制保持英文原样。
   - 代码、文档与提交记录中严禁暴露真实车辆蓝牙 MAC 地址。

---

## 6. 当前待真机验收与后续待办

### 6.1 高优：下楼靠近「电马儿」真车实测清单
- [ ] **亮屏目视核对最新 UI**：确认最新装机的响应式首页大卡、方案 A 空态翻转（点车图 ↔ 空态地图来回切换）以及桌面 `2×3` / `4×2` 小部件布局无遮挡、无多余空白。
- [ ] **首次连车自动记车位**：在车旁执行一次同步或触发 `ACL_CONNECTED`，核对：
  - 首页底栏自动显示完整停车地址 + 时间；
  - 点车图翻转加载高德浅灰真实路网瓦片并正确标出蓝点「车」；
  - 桌面小部件底部轻胶囊自动显示细线性图标 + 短地标。
- [ ] **一次完整通勤骑行实测**（建议先在「我的」页开启「始终允许」后台定位）：
  - 验证息屏下 `开机高频`（30s）BLE 同步 + GPS 位移 `≥25m` 轨迹打点密度；
  - 停车关机或离开蓝牙范围后，检查日志确认 `LocationTracker` 秒停 GPS 并固化末点停车位；
  - 在「记录 → 行程」点开本次骑行进入 `TrackDetailActivity`，验收高德路网底图清晰度、车速热力 / 掉电节点标注观感、点击节点浮条及 `geo:` 唤起高德/百度导航；
  - 连续两天往返后验证 300m 起终点聚类同路线能耗同比是否准确。
- [x] 六项快捷控车已由车主验证。
- [x] 车主确认官方 App 仅关闭、开启自动大灯各一次，已核对本车设置读数。
- [x] 时钟操作已用 12 月 13 日与 17 日的两次独立记录离线核对。
- [ ] 本应用的自动大灯、车辆音量、手动及自动仪表校时待实车验收。官方页面截图无法证明本应用执行成功。

### 6.2 工程收尾与发版前提醒
- **Git 仓库尚未提交**：当前工作区包含本轮 12-14 ~ 12-15 的全部新功能与重构改动（见 `git status`），建议上述真车实测通过后按主题清晰提交，并按需清理临时截屏文件。
- **正式发版前安全收紧**：将 `AndroidManifest.xml` 中 `DebugActivity` 的 `android:exported="true"` 改回 `false`，并替换测试签名 `debug.jks`。
- **单车数据模型限制**：`odo.db` 目前未按车辆分表，真机保留真实历史期间切勿连接模拟器或其他车辆混写记录。

---

## 7. 逆向分析与历史资料索引

- 完整逆向结论与真车抓包记录：`docs/REVERSE_ANALYSIS.md`、`docs/analysis/official_app_session_20261213.md`、`docs/analysis/ttp_field_table_20261214.md`、`docs/analysis/command_format_decoded.md`、`docs/analysis/frame_structure_confirmed.md`。
- 实车原始样本帧：`docs/analysis/frames/`（用于 `ttp_test` 与 `sync_test` 回归）。
- 脱壳反编译归档：`_archive/dexdump_20261214/`（含 `blecontrol` 关键类与协议校验源码）。
