# A209 车辆设置全量协议核验与实现记录（2026-12-20）

## 1. 适用范围与结论摘要

本记录仅适用于目标车辆 **雅迪 G26II-M 纯蓝牙款**（型号 `A209`、固件 `Z110109`、硬件 `I-808`、协议 `2.26`、车机软件 `1.9`）。

通过对官方应用 `8.8.14` 车辆业务分包（`YdCarSettingActivity`、`CarSettingsInlineOperationHelper`、各设置子页面 Activity、`VehicleSettingViewModel`、命令分发器 `th` 及 `BleBicycleCommandManager`）的完整链路还原，并与 2026 年 12 月 18 日 20:43–20:44 车主实车操作会话中的 14 条蓝牙写入帧及车况跳变序列逐字节比对，12 项车辆设置的最终状态如下：

- **已双重核验并开放实车控制的 10 项设置**：
  - 原有 3 项：`自动大灯`（`LIGHT`）、`车辆音量`（`VOLUME`）、`仪表校时`（`CLOCK`）。
  - 本次新增 7 项：`TCS 车身稳定`（`TCS`）、`报警音`（`ALARM`）、`设防模式`（`GUARD`）、`节能长续航`（`RANGE`）、`助力推行`（`WALK`）、`陡坡缓降`（`DESCENT`）、`坡道驻停`（`HOLD`）。
- **基于明确技术边界保持只读的 2 项设置**：
  - `密码解锁`（`PASSWORD`）：依赖雅迪云端同步校验密码与短信验证，纯本地离线应用保持只读以防车云状态失步。
  - `离车定时关机`（`SHUTDOWN`）：车况存在静止下电与离车落锁两套参数，官方页面含云端配置驱动的多条指令分支且缺少本车实测写入样本，保持只读。

---

## 2. 新增 7 项可写设置的源码与实车抓包对照表

所有指令均通过服务 B 写入特征 `bef8e821-9c21-4c9e-b632-bd58c1009f9f`（无应答写）发送 `YD 3E` 帧：
`59 44 3E <decl_len> 01 00 01 01 <params...> <chk> 4B 4A`，其中 `params[0] = 0xC8`（主账号 App 标识），除目标参数字节外其余参数位全部保持 `0xFF`（未指定），`chk` 为下标 `2` 至帧尾前一字节累加和的低 8 位。

| 设置项 | 官方入口与 SDK 分支 | 声明长度（整帧长） | 参数位修改（`params[0]=0xC8`） | 车况回读位域（`2A` 帧） | 12-18 实车抓包时刻与整帧 SHA-256 前 16 位 |
|---|---|---|---|---|---|
| **TCS 车身稳定** (`TCS`) | `CarSettingsInlineOperationHelper` / `BodyStabilityActivity` → `th(157)` → `case 157` | `0x29` = 41B（48B） | 开：`params[36] = 0xF8` (`chk=0x07`)<br>关：`params[36] = 0xF9` (`chk=0x08`) | `bits(d, 170, 0, 3)` (`tcsWorkMode`)<br>**`0` = 开，`1` = 关** | 开 `20:43:21.299` `60c1facab0caf3c5`<br>关 `20:43:24.981` `abd9eea4015b5752` |
| **报警音** (`ALARM`) | `VehicleAlarmActivity` → `th(98/99)` → `case 98 / 99` | `0x1E` = 30B（37B） | 开：`params[9] = 0x7F` (`chk=0x8E`)<br>关：`params[9] = 0x3F` (`chk=0x4E`) | `bits(d, 26, 0, 2)` (`alarmSoundSwitchAfterStatus`)<br>`1` = 开，`0` = 关 | 关 `20:43:27.411` `5556c09e9e41d33f`<br>开 `20:43:30.650` `7e190118879863b5` |
| **设防模式** (`GUARD`) | `ArmedModeActivity` → `th(141/142)` → `case 141 / 142` | `0x1E` = 30B（37B） | 自动设防(1)：`params[18] = 0x7F` (`chk=0x8E`)<br>不设防(0)：`params[18] = 0x3F` (`chk=0x4E`) | `bits(d, 29, 0, 2)` (`offModeStatus`)<br>`0` = 关机不设防，`1` = 关机自动设防 | 不设防 `20:43:35.534` `2d77baec6e4072bc`<br>自动 `20:43:38.297` `02b2767b80e6b59a` |
| **节能长续航** (`RANGE`) | `EnduranceModeActivity` → `th(221)` → `case 221` (`sl.c(11, val, 2, 3)`) | `0x1F` = 31B（38B） | 开长续航：`params[7] = 0xF3` (`chk=0x02`)<br>关(性能模式)：`params[7] = 0xF7` (`chk=0x06`) | `bits(d, 136, 6, 2)` (`longEnduranceStatus`)<br>**`0` = 开启长续航，`1` = 性能模式，`2` = 暂未开放** | 关(性能) `20:44:06.679` `2292f6cb9edf4ca9`<br>开(长续航) `20:44:13.701` `096276eef003e2f4` |
| **助力推行** (`WALK`) | `HelpPromoteActivity` → `th(168/169)` → `case 168 / 169` | `0x2A` = 42B（49B） | 开：`params[37] = 0xFD` (`chk=0x0C`)<br>关：`params[37] = 0xFC` (`chk=0x0B`) | `bits(d, 110, 6, 2)` (`helpCarState`)<br>`1` = 开，`0` = 关 | 关 `20:43:59.900` `0b2441f5abcc50c4`<br>开 `20:44:02.721` `c93c5faf3f872c82` |
| **陡坡缓降** (`DESCENT`) | `CarSettingsInlineOperationHelper` → `th(174/175)` → `case 174 / 175` | `0x2A` = 42B（49B） | 开：`params[37] = 0x7F` (`chk=0x8E`)<br>关：`params[37] = 0x3F` (`chk=0x4E`) | `bits(d, 171, 2, 2)` (`steepSlopeState`)<br>`1` = 开，`0` = 关 | 开 `20:44:20.156` `9093145b57607be7`<br>关 `20:44:23.218` `9813f718f6f492f7` |
| **坡道驻停** (`HOLD`) | `RampStopsActivity` → `th(176/177)` → `case 176 / 177` | `0x2A` = 42B（49B） | 开：`params[37] = 0xDF` (`chk=0xEE`)<br>关：`params[37] = 0xCF` (`chk=0xDE`) | `bits(d, 171, 4, 2)` (`rampSlopeState`)<br>`1` = 开，`0` = 关 | 开 `20:44:25.931` `d4d5d53c0a9a55a1`<br>关 `20:44:28.617` `e98baa509aab604bf` |

### 关键事实核验要点

1. **TCS 单参数独立性与二次确认**：
   - `CarSettingsInlineOperationHelper` 在主页直接调用 `CommandTempBean("TCS_BODY_STABILITY", !z ? 1 : 0)`，经 `th` 走 `BleBicycleCommandManager.case 157`，仅修改 `params[36]` 低 3 位，不读写能量回收或转把灵敏度参数。
   - 关闭 TCS 时官方注册了 `R.string.please_sure_close_tcs_body_stability`（「请确认是否关闭 TCS 车身稳定功能」），与 12-18 抓包中关闭前出现两次触摸抬手完全吻合。本应用已在关闭确认弹窗中同步该安全提示。
2. **节能长续航的反向状态码**：
   - `EnduranceModeActivity.refreshCheckBox()` 明确在 `longEnduranceStatus == 0` 时勾选「节能长续航」开关，点击切换时传入 `0`（`R.string.long_battery_life_mode`「节能长续航」）或 `1`（`R.string.turbo_mode`「性能模式」）；当上报 `2` 时遮罩置灰并提示「暂未开放」。
   - 这同时解释了 12-18 会话末态上报 `0` 而官方设置主页截图右侧显示「节能长续航」的现象。
3. **周期车况延迟一帧现象**：
   - 12-18 会话中，TCS、助力推行、节能长续航、陡坡缓降、坡道驻停在手机发出 `3E` 帧后约 `0.3~0.4s` 先到达一帧车机周期旧值，约 `1.0s` 到达首帧新值，`1.6s` 到达第二帧新值。`SettingChange` 状态机在写回调完成后遇到旧值保持 `WAIT` 不重发，收到间隔 `100ms~3000ms` 的连续两帧独立目标值后确认 `VERIFIED`。

---

## 3. 两项保持只读设置的依据

1. **密码解锁 (`PASSWORD`)**：
   - `PassWordUnlockActivity` 中，`passwordUnlockStatus`（偏移 `49` bit `2..3`）为 `0` 或 `2` 时开关均显示关闭（解释了本车上报 `2` 而官方截图显示「已关闭」），`1` 为开启。
   - 该页面在进入与切换时会请求云端 `PwdMsgBean.unlockPassword` 并与车机 `powerOnPwd`（偏移 `153..154`）比对，不一致将弹出全屏异常恢复遮罩；忘记密码需云端账号短信验证码。本应用不接入雅迪云端，故严格保持只读，并在 `A209` 匹配版本下准确展示「已关闭（状态 2）」。
2. **离车定时关机 (`SHUTDOWN`)**：
   - `VehicleSettingViewModel` 证实车况存在两套独立字段：静止定时下电（偏移 `31`，`ScheduledShutDownActivity` / `ScheduledShutDown2Activity`，`case 123/124/125`，本车值 `10` 为 `10` 分钟）与离车自动关机/落锁（偏移 `36`，`AutoShutDownActivity`，编码 `0..3` 对应 `3s / 5s / 10s / 15s`，本车值 `3` 为 `15s`）。
   - `AutoShutDownActivity.onSwClick()` 依赖云端下发的 `CarSettingBean` 决定是否联动边撑感应等多条指令分支，而 12-18 会话未操作此项，缺少本车实测写入样本，故保持只读。

---

## 4. 代码落地与离线回归验证

- **核心实现文件**：
  - [Protocol.java](../../app/src/main/java/com/yadea/odo/core/Protocol.java)：新增 `tcs`、`alarmSound`、`guardMode`、`longEndurance`、`walkAssist`、`steepSlope`、`rampHold` 单参数 `3E` 帧构造。
  - [TtpParser.java](../../app/src/main/java/com/yadea/odo/core/TtpParser.java)：补充对应包级位域读取方法，并将 `onOffStatus`（偏移 `78` 低 5 位）对齐官方 `VehicleService` 区间（`0..7` 映射为「已开机」，`8..16` 映射为「已关机」）。
  - [VehicleSwitchChange.java](../../app/src/main/java/com/yadea/odo/core/VehicleSwitchChange.java) / [GuardModeChange.java](../../app/src/main/java/com/yadea/odo/core/GuardModeChange.java)：继承 `SettingChange`，执行车型/固件/版本门禁、零速检查、有效初值核验与连续双帧确认。
  - [VehicleCapabilities.java](../../app/src/main/java/com/yadea/odo/core/VehicleCapabilities.java) / [VehicleSettings.java](../../app/src/main/java/com/yadea/odo/core/VehicleSettings.java) / [SyncManager.java](../../app/src/main/java/com/yadea/odo/core/SyncManager.java)：按 `A209 / Z110109` 与 `2.26 / 1.9` 版本精确开放能力与状态解析。
  - [VehicleSettingsActivity.java](../../app/src/main/java/com/yadea/odo/VehicleSettingsActivity.java) / [TabsRenderer.java](../../app/src/main/java/com/yadea/odo/ui/TabsRenderer.java)：重构为方案 C 无头卡直达布局（原型见 [vehicle_settings_prototype.html](../vehicle_settings_prototype.html)）——去除顶部工程版本头卡与三列前置条件框，进页直达白卡内嵌 2×3 快捷磁贴（开启态为品牌柔橙底 `R.color.brand_soft` + `R.color.brand` 白字胶囊，首组标题行与顶栏状态胶囊均可一键刷新，仅在正在核对或行驶锁定时浮出轻提示条），设防模式与车辆音量采用 `seg_on/seg_off` 原生分段直选，常规操作一点即发（仅关闭 TCS 保留防滑确认），同时移除离线演示与读数对比调试入口及未上报的 4 行自定义原始码。
- **离线回归测试**：
  - [RemainingSettingsChangeTest.java](../../tools/sync_test/RemainingSettingsChangeTest.java)：14 条实车抓包整帧 SHA-256 摘要比对、非目标位全 `0xFF` 断言、延迟旧值容忍及异常门禁测试（806 项检查）。
  - [SettingsCatalogTest.java](../../tools/settings_flow_test/SettingsCatalogTest.java)：12 项设置能力边界与跨车型/跨版本隔离检查（142 项检查）。

运行以下命令可执行全套离线回归验证：

```bash
export PATH=/opt/homebrew/opt/openjdk/bin:/usr/bin:/bin
for s in ttp_test ble_uuid_test track_test energy_test config_test sync_test settings_flow_test; do
  bash "tools/$s/run.sh"
done
python3 -B -m unittest discover -s tools/hci_parse -p 'test_*.py'
```
