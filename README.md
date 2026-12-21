# 雅迪里程（YadeaOdo）

一款轻量级原生 Java Android 应用（`minSdk 26 / targetSdk 34`，JDK 8），通过**纯本地 BLE（低功耗蓝牙）**与雅迪电动车通信，**无需登录雅迪账号、不依赖官方云端服务**，提供离线车况采集、本地控车、车辆设置、能耗与续航统计、停车位记忆与骑行轨迹分析，以及 7 款可自定义配色与按键的桌面小部件。

> 当前已实测验证车型：雅迪 **G26II-M 纯蓝牙款**（硬件/固件：`A209` / `Z110109` / `I-808`，协议 `2.26`，车机软件 `1.9`）。

---

## 核心特性

### 1. 纯本地 BLE 离线通信与控车
- **离线本地握手**：自动读取服务 A 14 字节随机挑战并完成本地握手应答，解决车辆久置后无响应问题。
- **177 字节 `YD 2A` 车况帧全量解析**：精准读取总里程、单次里程、实测电量（缺失态与实测态严格隔离）、整 km/h 车速、开关机/驻车/灯光/安防/驾驶状态等 38 项实车有效字段，并对高配车型扩展字段（电压、电流、温度、故障码）自动浮现。
- **6 项快捷控车**：支持 `开机 / 关机 / 锁车 / 解锁 / 寻车 / 开座垫`（`3E` 指令通道）。
- **10 项车辆设置**：已完成官方源码与实车抓包逐字节核验，支持自动大灯、三档车辆音量、仪表校时（含可选连车自动校时）、TCS 车身稳定、报警音、设防模式、节能长续航、助力推行、陡坡缓降、坡道驻停；均带零速检查与连续双帧回读确认，密码解锁与离车定时关机保持安全只读。

### 2. 4 态事件驱动后台与息屏同步
- 基于 `AlarmManager.setExactAndAllowWhileIdle` 与系统蓝牙 `ACL_CONNECTED` / `ACL_DISCONNECTED` 硬件广播零耗电唤醒，仅在同步会话期间短暂持有 `PARTIAL_WAKE_LOCK`。
- **智能频率切换**：开机高频（默认 30s）→ 驻车守候（前 5 分钟 20s 轻探）→ 关机值守（低频）→ 离车休眠（退避），并具备多通道连接冲突容错与控车后自动补刷。

### 3. 零静态耗电停车定位与骑行轨迹
- **强关联车辆铁律**：仅在真实蓝牙连车事件或开机骑行位移时更新停车位，绝不误把手机当前位置记作车位。
- **首页车图原地翻转迷你地图**：支持高德浅灰路网瓦片二级缓存、离网降级示意路网、自定义爱车图片以及一键唤起高德/百度步行寻车导航。
- **全屏骑行轨迹与能耗监控**：自动按行程、充电周期、10% 电量区间统计每 10% 电量行驶里程并估算剩余续航，支持车速热力图、掉电节点标注与 300m 同路线能耗同比。

### 4. 七款桌面小部件 × 三套配色 × 自定义四键
支持 `4×2`（里程圆环 / 电量横条 / 暖白续航 / 深色仪表）、`2×3`（四键控车 / 大图车况）与 `2×2`（迷你方卡）共 7 种布局，提供通勤橙 / 续航蓝 / 石墨黑三套实时配色，并可在 16 项控车与车辆设置中自由配置底部 4 个快捷按钮。

![桌面小部件示例](docs/widgets_android_20261217.png)

---

## 设计原型与协议研究资料

本仓库完整保留了交互原型、协议逆向分析与实车抓包核验资料（所有个人隐私与第三方密钥均已脱敏）：

| 类别 | 文档路径 | 说明 |
|---|---|---|
| 项目全景与交接 | [HANDOVER.md](HANDOVER.md) | 架构地图、迭代记录、开发约束与实车验收清单 |
| UI 交互总原型 | [docs/yadea_ui_prototype.html](docs/yadea_ui_prototype.html) | App 与 7 款小部件交互预览（支持 360/393/430dp 屏宽切换） |
| 底部抽屉原型 | [docs/dialog_redesign_prototype.html](docs/dialog_redesign_prototype.html) | 全应用统一 HyperOS 风格悬浮底部抽屉设计稿 |
| 车辆设置原型 | [docs/vehicle_settings_prototype.html](docs/vehicle_settings_prototype.html) | 2×3 快捷磁贴与原生分段直选车辆设置页设计稿 |
| 车辆设置协议核验 | [docs/analysis/vehicle_settings_impl_20261220.md](docs/analysis/vehicle_settings_impl_20261220.md) | A209 10 项设置 3E 指令与真车抓包逐字节核验 |
| TTP 2A 完整位域表 | [docs/analysis/ttp_full_bitfield_20261215.md](docs/analysis/ttp_full_bitfield_20261215.md) | 177 字节车况帧 288 项位域全表 |
| BLE 逆向分析总览 | [docs/REVERSE_ANALYSIS.md](docs/REVERSE_ANALYSIS.md) | 早期蓝牙服务、帧结构与 SDK 逆向分析结论 |
| 3E 指令与校验解码 | [docs/analysis/command_format_decoded.md](docs/analysis/command_format_decoded.md) | 帧头/帧尾、累加校验与指令构造说明 |
| Scooter 配置帧分析 | [docs/analysis/official_scooter_commands_20261216.md](docs/analysis/official_scooter_commands_20261216.md) | CRC16-XMODEM 配置帧研究记录 |

---

## 快速开始

### 环境依赖
- JDK 8+（例如 macOS Homebrew OpenJDK）
- Android SDK（`build-tools 35.0.0` + `platforms/android-34`）

### 1. 运行全部回归测试（7 套 Java + Python 自测）
```bash
for s in ttp_test ble_uuid_test track_test energy_test config_test sync_test settings_flow_test; do
  bash "tools/$s/run.sh"
done
python3 -B -m unittest discover -s tools/hci_parse -p 'test_*.py'
```

### 2. 可选：配置高德融合定位 Key
本应用默认支持纯系统原生定位与高德路网瓦片；如需启用高德 SDK 室内/楼下高精度单点融合定位，请在项目根目录创建本地文件 `local.properties`（已被 `.gitignore` 忽略，不会入库）：

```properties
AMAP_KEY=你的高德Android定位Key
```

也可以在构建时直接通过环境变量传入 `AMAP_KEY`。未配置时会自动静默回退至系统原生定位，不影响任何功能。

### 3. 编译与安装
项目支持无 Android Studio 的纯 SDK 命令行快速打包（首次本地构建若缺少 `debug.jks` 会自动生成本地调试签名）：

```bash
# 本地联调包（输出 YadeaOdo.apk）
bash build_standalone.sh

# 正式发布包（需先运行 tools/make_release_keystore.sh 生成本地 release.jks）
RELEASE_STORE_PASS=你的密钥库口令 SIGN=release bash build_standalone.sh

# 无损覆盖安装（保留本机已有数据库与车辆绑定）
adb install -r YadeaOdo.apk
```

---

## 安全与免责声明
- 本项目仅通过本地 BLE 与自有车辆通信，不接入任何官方云端接口、不绕过账号鉴权体系，仅供个人学习与自有车辆数据可视化使用。
- 签名密钥库（`*.jks` / `*.keystore`）、安装包产物（`*.apk`）以及本地 `local.properties` 均已纳入 `.gitignore`，请妥善在本地保管发布签名密钥，切勿提交到公开仓库。
