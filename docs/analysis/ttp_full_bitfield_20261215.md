# TTP 2A 帧完整位域表（官方 SDK 全量逆向，2026-12-15）

来源：`_archive/dexdump_20261214/jadx52_blecontrol/ej6.java`（官方 `TtpParseUtils` 反编译）

提取方式：解析 `ej6.z(byte[])` 全部赋值语句，包含局部变量中转（`fH2 = H(bArr,40,41)` 再 `ttpInfo.busbarVoltage = fH2`）与 `wk` 常量展开（300 个常量已全部还原）。

统计：**288** 个字段，本项目已实现 **100**，缺口 **188**。

## 1. 取位方法语义

| 方法 | 位宽 | 掩码 / 范围 | 无效判据 | 说明 |
|---|---|---|---|---|
| `l(b,off,bit)` | 1 | `1<<bit` | `==1` | 单 bit，值为 1 视为未上报 |
| `G(b,off,bit)` | 2 | `3<<bit` | `==3` | |
| `C(b,off,bit)` | 3 | `7<<bit` | `==7` | |
| `d(b,off,bit)` | 4 | `15<<bit` | `==15` | |
| `c(b,off,bit)` | 5 | `31<<bit` | `==31` | |
| `B(b,off,bit)` | 6 | `63<<bit` | `==63` | |
| `m(b,off)` | 8 | 整字节 | 越界 | |
| `q(b,off)` | 8 | 整字节 | `==255` | 按有符号 byte 读 |
| `p(b,off)` | 8 | 整字节 | 越界 | 输出 2 位大写 HEX |
| `H(b,a,c)` | 16 | 字节 a、c | `==65535` | `w92.q` |
| `D(b,a,b,c)` | 24 | 三字节 | `==16777215` | `w92.r` |
| `e(b,a,b,c,d)` | 32 | 四字节 | `==-1` | `w92.s` |
| `J(b,a,b)` | 16 | `(b[b]&255)\|((b[a]&255)<<8)` | - | a 为高字节，字节对调 |

`bit` 是低位起始位，等价于本项目 `TtpParser.bits(d, off, bit, len)`。

## 2. 重点字段（本次新解出）

| 用途 | 官方字段 | 坐标 | 换算 | 项目 |
|---|---|---|---|---|
| TCS 工作模式 | `tcsWorkMode` | off=170 bit=0 w=3 | 直接取值 | 已实现 |
| **TCS 自定义配置** | `customizeTcs` | **off=138 bit=4 w=2** | 直接取值 | **缺口** |
| **经度** | `longitude` | **off=56..59 w=32** | `v/1800000.0 - 180.0` | **缺口** |
| **纬度** | `latitude` | **off=60..63 w=32** | `v/1800000.0 - 90.0` | **缺口** |
| 故障码数量 | `faultCodeAmount` | off=89 bit=0 w=5 | 直接取值 | 已实现 |
| 故障码协议版本 V1 | `faultCodeProtocolVersion1` | off=89 bit=5 w=3 | 直接取值 | 缺口 |
| 故障码协议版本 V2 | `faultCodeProtocolVersion2` | off=90 w=8 | `==242` 走 V2 | 已实现 |
| 故障码 V1（8x16） | `faultCode0..7` | 91,93,95,97,99,101,103,105 | `J()` | 缺口 |
| 故障码 V2（16x8） | `faultCode8..15` | 99..106 | `m()` | 缺口 |

经纬度换算（`ej6.z()` 原文）：

```java
longitude = e(frame, 56, 57, 58, 59) / 1800000.0 - 180.0;
latitude  = e(frame, 60, 61, 62, 63) / 1800000.0 -  90.0;
```

## 3. 全字段表

| offset | bit | 宽 | 官方字段名 | 原始调用 | 本项目 |
|---|---|---|---|---|---|
| 4 | - | 8 | `protocolSecondaryVersionCode` | `m(bArr, 4)` | OK |
| 5 | - | 8 | `protocolPrimaryVersionCode` | `m(bArr, 5)` | OK |
| 6 | - | 8 | `softwareSecondaryVersionCode` | `m(bArr, 6)` | OK |
| 7 | - | 8 | `softwarePrimaryVersionCode` | `m(bArr, 7)` | OK |
| 8 | 0 | 3 | `parkingStatus` | `C(bArr, 8, 0)` | OK |
| 8 | 6 | 2 | `electricScooterLightStatus` | `G(bArr, 8, 6)` |  |
| 8 | 6 | 2 | `eBikeLightStatus` | `G(bArr, 8, 6)` |  |
| 9 | - | 16 | `accountPermissions` | `H(bArr, 9, 0)` |  |
| 9 | 5 | 3 | `atmosphereShowMode` | `C(bArr, 9, 5)` |  |
| 10 | - | 8 | `atmosphereRgb1r` | `m(bArr, 10)` |  |
| 10 | 4 | 4 | `electricScooterPowerGear` | `d(bArr, 10, 4)` |  |
| 10 | 4 | 4 | `eBikePowerGear` | `d(bArr, 10, 4)` |  |
| 11 | - | 8 | `eBikeEMachineryTemp` | `q(bArr, 11)` |  |
| 11 | - | 8 | `atmosphereRgb1g` | `m(bArr, 11)` |  |
| 11 | - | 8 | `electricScooterMotorTemperature` | `m(bArr, 11) (via iM)` |  |
| 12 | - | 16 | `electricScooterMotorPower` | `H(bArr, 12, 13)` |  |
| 12 | - | 16 | `eBikeEMachineryPower` | `H(bArr, 12, 13)` |  |
| 12 | - | 8 | `atmosphereRgb1b` | `m(bArr, 12)` |  |
| 13 | - | 8 | `atmosphereRgb2r` | `m(bArr, 13)` |  |
| 14 | - | 16 | `electricScooterMotorSpeed` | `H(bArr, 14, 15)` |  |
| 14 | - | 16 | `eBikeEMachinerySpeed` | `H(bArr, 14, 15)` |  |
| 14 | - | 8 | `atmosphereRgb2g` | `m(bArr, 14)` |  |
| 15 | - | 8 | `atmosphereRgb2b` | `m(bArr, 15)` |  |
| 16 | - | 16 | `electricScooterCyclingPower` | `H(bArr, 16, 17) (via fH)` |  |
| 16 | - | 16 | `eBikeRidingPower` | `H(bArr, 16, 17) (via fH8)` |  |
| 18 | - | 8 | `electricScooterPedalFrequency` | `m(bArr, 18)` |  |
| 18 | - | 8 | `eBikeTapFrequency` | `m(bArr, 18)` |  |
| 19 | - | 8 | `electricScooterCyclingSingleTimeMin` | `m(bArr, 19)` |  |
| 19 | - | 8 | `eBikeRidingTimeMin` | `m(bArr, 19)` |  |
| 20 | - | 8 | `electricScooterCyclingSingleTimeHour` | `m(bArr, 20)` |  |
| 20 | - | 8 | `eBikeRidingTimeHour` | `m(bArr, 20)` |  |
| 21 | 0 | 2 | `bleKeyStatus` | `G(bArr, 21, 0)` | OK |
| 21 | 2 | 2 | `vehicleLockBatteryPlatformStatus` | `G(bArr, 21, 2)` |  |
| 21 | 2 | 2 | `atmosphereColorMode` | `G(bArr, 21, 2)` |  |
| 21 | 4 | 2 | `vehicleReportLossStatus` | `G(bArr, 21, 4)` | OK |
| 21 | 6 | 2 | `vehicleFunctionalLimitBatteryStringModificationStatus` | `G(bArr, 21, 6)` |  |
| 22 | 0 | 3 | `bleKeyDistanceLevel` | `C(bArr, 22, 0)` | OK |
| 22 | 3 | 3 | `bleParingStatus` | `C(bArr, 22, 3)` |  |
| 23 | - | 8 | `electricScooterCyclingTotalTimeMin` | `m(bArr, 23)` |  |
| 23 | - | 8 | `eBikeRidingTotalTimeMin` | `m(bArr, 23)` |  |
| 24 | - | 16 | `electricScooterCyclingTotalTimeHour` | `H(bArr, 24)` |  |
| 24 | - | 16 | `eBikeRidingTotalTimeHour` | `H(bArr, 24, 25)` |  |
| 26 | 0 | 2 | `alarmSoundSwitchAfterStatus` | `G(bArr, 26, 0)` | OK |
| 26 | 2 | 2 | `pushModeAfterStatus` | `G(bArr, 26, 2)` |  |
| 26 | 4 | 2 | `tiltWarningStatus` | `G(bArr, 26, 4)` | OK |
| 26 | 6 | 2 | `bleAutoTurnOnOffStatus` | `G(bArr, 26, 6)` |  |
| 27 | 0 | 3 | `bleAutoTurnOnOffGearStatus` | `C(bArr, 27, 0)` |  |
| 27 | 3 | 2 | `withGoHomeStatus` | `G(bArr, 27, 3)` |  |
| 27 | 5 | 3 | `withGoHomeTimeStatus` | `C(bArr, 27, 5)` |  |
| 28 | 2 | 3 | `alarmSensitivityStatus` | `C(bArr, 28, 2)` | OK |
| 28 | 5 | 3 | `atmosphereOperationMode` | `C(bArr, 28, 5)` |  |
| 29 | 0 | 2 | `offModeStatus` | `G(bArr, 29, 0)` | OK |
| 29 | 2 | 1 | `oneKeyEnable` | `l(bArr, 29, 2)` |  |
| 29 | 3 | 2 | `brightnessAdjustSwitch` | `G(bArr, 29, 3)` |  |
| 29 | 5 | 3 | `wifiStatus` | `C(bArr, 29, 5)` | OK |
| 29 | 5 | 2 | `wifiStatusNew` | `G(bArr, 29, 5)` |  |
| 30 | 0 | 2 | `dvrWifiStatus` | `G(bArr, 30, 0)` |  |
| 30 | 0 | 2 | `wifiP2pStatus` | `G(bArr, 30, 0)` |  |
| 31 | 0 | 2 | `vehiclePowerDownStatus` | `G(bArr, 31, 0)` | OK |
| 31 | 2 | 6 | `vehiclePowerDownTimeStatus` | `B(bArr, 31, 2)` | OK |
| 32 | 0 | 2 | `withOnVehicleStatus` | `G(bArr, 32, 0)` |  |
| 32 | 2 | 3 | `withOnVehicleTimeStatus` | `C(bArr, 32, 2)` |  |
| 32 | 6 | 2 | `maximumSpeedModeStatus` | `G(bArr, 32, 6)` | OK |
| 32 | 6 | 2 | `maxSpeedLimitMode` | `G(bArr, 32, 6)` | OK |
| 33 | - | 8 | `maximumSpeedDefault` | `m(bArr, 33)` | OK |
| 33 | - | 8 | `customSoundClear` | `m(bArr, 33)` | OK |
| 34 | - | 8 | `maximumSpeedCurrent` | `m(bArr, 34)` | OK |
| 35 | 0 | 2 | `aplStatus` | `G(bArr, 35, 0)` | OK |
| 35 | 0 | 2 | `ambientStatus` | `G(bArr, 35, 0)` | OK |
| 35 | 2 | 3 | `aplColorStatus` | `C(bArr, 35, 2)` | OK |
| 35 | 2 | 4 | `ambientColor` | `d(bArr, 35, 2)` |  |
| 35 | 5 | 2 | `aplBreathStatus` | `G(bArr, 35, 5)` |  |
| 35 | 6 | 2 | `capacitySwitchStatus` | `G(bArr, 35, 6)` |  |
| 36 | 0 | 2 | `aplBreathFrequency` | `G(bArr, 36, 0)` | OK |
| 36 | 0 | 2 | `workMode` | `G(bArr, 36, 0)` | OK |
| 36 | 2 | 2 | `leaveVehicleAutoLockStatus` | `G(bArr, 36, 2)` | OK |
| 36 | 4 | 3 | `leaveVehicleAutoLockTimeStatus` | `C(bArr, 36, 4)` | OK |
| 37 | 0 | 2 | `sideBraceStatus` | `G(bArr, 37, 0)` | OK |
| 37 | 2 | 2 | `sideBraceCurrent` | `G(bArr, 37, 2)` | OK |
| 37 | 4 | 2 | `pushModeStatus` | `G(bArr, 37, 4)` |  |
| 37 | 6 | 2 | `squabSensingStatus` | `G(bArr, 37, 6)` | OK |
| 38 | 0 | 2 | `slideModePowerRecoverStatus` | `G(bArr, 38, 0)` | OK |
| 38 | 2 | 3 | `slideModePowerRecoverCurrent` | `C(bArr, 38, 2)` | OK |
| 38 | 5 | 2 | `brakeModePowerRecoverFunctionStatus` | `G(bArr, 38, 5)` |  |
| 39 | 0 | 3 | `brakeModePowerRecoverGearStatus` | `C(bArr, 39, 0)` |  |
| 39 | 0 | 3 | `almConfigFailureCause` | `C(bArr, 39, 0)` |  |
| 39 | 3 | 2 | `liftSpeedLimitModeStatus` | `G(bArr, 39, 3)` | OK |
| 40 | - | 16 | `busbarVoltage` | `H(bArr, 40, 41) (via fH2)` | OK |
| 42 | - | 16 | `busbarCurrent` | `H(bArr, 42, 43) (via fH3)` | OK |
| 44 | - | 16 | `actualSpeedOfMotor` | `H(bArr, 44, 45) (via iH)` |  |
| 46 | 0 | 2 | `panelThemeCurrent` | `G(bArr, 46, 0)` |  |
| 46 | 2 | 2 | `panelThemeChangeStatus` | `G(bArr, 46, 2)` |  |
| 46 | 4 | 2 | `rideModeAutoParkingStatus` | `G(bArr, 46, 4)` |  |
| 46 | 4 | 2 | `derivatives` | `G(bArr, 46, 4)` |  |
| 46 | 4 | 2 | `laterIotStatus` | `G(bArr, 46, 4)` |  |
| 46 | 6 | 2 | `iotRemoveAlarm` | `G(bArr, 46, 6)` | OK |
| 46 | 6 | 2 | `removeAlarm` | `G(bArr, 46, 6)` | OK |
| 47 | 0 | 6 | `rideModeAutoParkingSeconds` | `B(bArr, 47, 0)` |  |
| 47 | 2 | 2 | `otdSwitch` | `G(bArr, 47, 2)` |  |
| 47 | 4 | 2 | `customSoundSwitch` | `G(bArr, 47, 4)` |  |
| 47 | 6 | 2 | `bleKeyAutoOffStatus` | `G(bArr, 47, 6)` | OK |
| 47 | 6 | 2 | `seatPowerStatus` | `G(bArr, 47, 6)` | OK |
| 48 | 0 | 6 | `bleKeyAutoOffSeconds` | `B(bArr, 48, 0)` |  |
| 48 | 6 | 2 | `removeOverSpeedPromptStatus` | `G(bArr, 48, 6)` | OK |
| 49 | 0 | 6 | `headlightDelayOffSeconds` | `B(bArr, 49, 0)` |  |
| 49 | 2 | 2 | `passwordUnlockStatus` | `G(bArr, 49, 2)` | OK |
| 49 | 4 | 2 | `passwordUnlockSettingResult` | `G(bArr, 49, 4)` |  |
| 49 | 6 | 2 | `alarmRingThemeChangeStatus` | `G(bArr, 49, 6)` |  |
| 50 | 0 | 2 | `alarmRingThemeCurrent` | `G(bArr, 50, 0)` |  |
| 50 | 2 | 2 | `sideBraceRingStatus` | `G(bArr, 50, 2)` |  |
| 50 | 4 | 2 | `squabSensingRingStatus` | `G(bArr, 50, 4)` |  |
| 50 | 6 | 2 | `readyP` | `G(bArr, 50, 6)` | OK |
| 50 | 6 | 2 | `moveVehicleMode` | `G(bArr, 50, 6)` | OK |
| 51 | 0 | 3 | `alarmWarningMode` | `C(bArr, 51, 0)` |  |
| 51 | 3 | 3 | `alarmWarningVolumeLevel` | `C(bArr, 51, 3)` | OK |
| 51 | 6 | 2 | `turnSignalReturnsAutomaticallyStatus` | `G(bArr, 51, 6)` | OK |
| 52 | 0 | 2 | `automaticHeadlightFunctionStatus` | `G(bArr, 52, 0)` | OK |
| 52 | 2 | 3 | `ODOResidualZeroTimesStatus` | `C(bArr, 52, 2)` |  |
| 52 | 5 | 2 | `vehicleSilenceStatus` | `G(bArr, 52, 5)` | OK |
| 53 | 0 | 2 | `remainingMileageDebugStatus` | `G(bArr, 53, 0)` |  |
| 53 | 2 | 2 | `trunkLockStatus` | `G(bArr, 53, 2)` |  |
| 53 | 4 | 2 | `trunkDoorStatus` | `G(bArr, 53, 4)` | OK |
| 53 | 6 | 2 | `squabLockStatus` | `G(bArr, 53, 6)` |  |
| 54 | 0 | 2 | `squabDoorStatus` | `G(bArr, 54, 0)` |  |
| 54 | 2 | 2 | `batteryTankLockStatus` | `G(bArr, 54, 2)` |  |
| 54 | 4 | 2 | `batteryTankDoorStatus` | `G(bArr, 54, 4)` |  |
| 54 | 6 | 2 | `electronicTapLockSensorStatus` | `G(bArr, 54, 6)` |  |
| 55 | 0 | 2 | `brakeSwitchStatus` | `G(bArr, 55, 0)` |  |
| 55 | 2 | 2 | `gsmStatus` | `G(bArr, 55, 2)` | OK |
| 55 | 4 | 2 | `gpsStatus` | `G(bArr, 55, 4)` | OK |
| 55 | 6 | 2 | `addBluetoothKey` | `G(bArr, 55, 6)` |  |
| 56 | - | 8 | `configCodePart0` | `p(bArr, 56)` |  |
| 56 | - | 32 | `longitude` | `e(bArr, 56, 57, 58, 59) (via dE)` |  |
| 57 | - | 8 | `configCodePart1` | `p(bArr, 57)` |  |
| 58 | - | 8 | `configCodePart2` | `p(bArr, 58)` |  |
| 59 | - | 8 | `configCodePart3` | `p(bArr, 59)` |  |
| 60 | - | 8 | `configCodePart4` | `p(bArr, 60)` |  |
| 60 | - | 32 | `latitude` | `e(bArr, 60, 61, 62, 63) (via dE2)` |  |
| 61 | - | 8 | `configCodePart5` | `p(bArr, 61)` |  |
| 62 | - | 8 | `configVersionMinor` | `m(bArr, 62)` | OK |
| 63 | - | 8 | `configVersionMajor` | `m(bArr, 63)` | OK |
| 64 | 0 | 2 | `headlightStatus` | `G(bArr, 64, 0)` | OK |
| 64 | 2 | 2 | `highBeamStatus` | `G(bArr, 64, 2)` | OK |
| 64 | 4 | 2 | `positionLampStatus` | `G(bArr, 64, 4)` | OK |
| 64 | 6 | 2 | `vehiclePowerStatus` | `G(bArr, 64, 6)` |  |
| 65 | 0 | 3 | `alarmTurnSignalStatus` | `C(bArr, 65, 0)` |  |
| 65 | 3 | 2 | `metricSystemStatus` | `G(bArr, 65, 3)` |  |
| 66 | 0 | 4 | `waringMode` | `d(bArr, 66, 0)` |  |
| 66 | 4 | 4 | `totalBatteryCount` | `d(bArr, 66, 4)` | OK |
| 67 | - | 16 | `remainingMileage` | `H(bArr, 67, 68)` |  |
| 69 | - | 32 | `currentOdoValue` | `e(bArr, 69, 70, 71, 72) (via fE)` |  |
| 73 | - | 8 | `totalBatterySoc` | `m(bArr, 73)` |  |
| 73 | - | 16 | `currentTripValue` | `H(bArr, 73, 74) (via fH4)` |  |
| 74 | - | 8 | `auxiliaryBattery2Soc` | `m(bArr, 74)` |  |
| 75 | - | 16 | `currentSpeedValue` | `H(bArr, 75, 76) (via fH5)` |  |
| 77 | 0 | 2 | `realKeyStatus` | `G(bArr, 77, 0)` | OK |
| 77 | 2 | 3 | `speedGear` | `C(bArr, 77, 2)` | OK |
| 78 | 0 | 5 | `onOffStatus` | `c(bArr, 78, 0)` | OK |
| 78 | 5 | 2 | `whistleMode` | `G(bArr, 78, 5)` |  |
| 79 | 0 | 2 | `whistleCurrentStatus` | `G(bArr, 79, 0)` | OK |
| 79 | 2 | 3 | `nfcWorkMode` | `C(bArr, 79, 2)` |  |
| 79 | 5 | 3 | `nfcLearningCardMode` | `C(bArr, 79, 5)` |  |
| 80 | - | 16 | `totalBatteryVoltage` | `H(bArr, 80, 81) (via fH6)` | OK |
| 82 | - | 16 | `totalBatteryElectricity` | `H(bArr, 82, 83) (via fH7)` | OK |
| 84 | 0 | 4 | `batteryWorkingStatus` | `d(bArr, 84, 0)` |  |
| 84 | 4 | 3 | `batteryChargingStatus` | `C(bArr, 84, 4)` | OK |
| 85 | - | 16 | `tBFullChargeRemainingMin` | `H(bArr, 85, 86)` | OK |
| 87 | - | 8 | `pBElectricitySoc` | `m(bArr, 87)  [三元: ==-1 或 >200 判无效, ×0.5]` |  |
| 88 | - | 8 | `sBElectricitySoc` | `m(bArr, 88)  [三元: ==-1 或 >200 判无效, ×0.5]` | OK |
| 89 | - | 0 | `faultCodes` | `w(arrayList, faultCodeProtocolVersion2)` |  |
| 89 | 0 | 5 | `faultCodeAmount` | `c(bArr, 89, 0)` | OK |
| 89 | 5 | 3 | `faultCodeProtocolVersion1` | `C(bArr, 89, 5)` |  |
| 90 | - | 8 | `faultCodeProtocolVersion2` | `m(bArr, 90)` | OK |
| 91 | - | 16 | `faultCode0` | `J(bArr, 91, 92)` |  |
| 93 | - | 16 | `faultCode1` | `J(bArr, 93, 94)` |  |
| 95 | - | 16 | `faultCode2` | `J(bArr, 95, 96)` |  |
| 97 | - | 16 | `faultCode3` | `J(bArr, 97, 98)` |  |
| 99 | - | 16 | `faultCode4` | `J(bArr, 99, 100)` |  |
| 99 | - | 8 | `faultCode8` | `m(bArr, 99)` |  |
| 100 | - | 8 | `faultCode9` | `m(bArr, 100)` |  |
| 101 | - | 16 | `faultCode5` | `J(bArr, 101, 102)` |  |
| 101 | - | 8 | `faultCode10` | `m(bArr, 101)` |  |
| 102 | - | 8 | `faultCode11` | `m(bArr, 102)` |  |
| 103 | - | 16 | `faultCode6` | `J(bArr, 103, 104)` |  |
| 103 | - | 8 | `faultCode12` | `m(bArr, 103)` |  |
| 104 | - | 8 | `faultCode13` | `m(bArr, 104)` |  |
| 105 | - | 16 | `faultCode7` | `J(bArr, 105, 106)` |  |
| 105 | - | 8 | `faultCode14` | `m(bArr, 105)` |  |
| 106 | - | 8 | `faultCode15` | `m(bArr, 106)` |  |
| 107 | - | 8 | `eBikeBatteryHealth` | `m(bArr, 107)` | OK |
| 108 | 0 | 4 | `smartKeysLongClickStatus` | `d(bArr, 108, 0)` |  |
| 108 | 0 | 4 | `customFunctionLong` | `d(bArr, 108, 0)` |  |
| 108 | 4 | 4 | `smartKeysShortClickStatus` | `d(bArr, 108, 4)` |  |
| 108 | 4 | 4 | `customFunctionShort` | `d(bArr, 108, 4)` |  |
| 109 | 0 | 2 | `simulatedSoundWaveStatus` | `G(bArr, 109, 0)` | OK |
| 109 | 2 | 4 | `simulatedSoundWaveModeStatus` | `d(bArr, 109, 2)` |  |
| 109 | 6 | 2 | `absFunctionStatus` | `G(bArr, 109, 6)` | OK |
| 110 | 0 | 2 | `batteryBindStatus` | `G(bArr, 110, 0)` | OK |
| 110 | 2 | 2 | `batteryMutualRecognition` | `G(bArr, 110, 2)` | OK |
| 110 | 2 | 2 | `blueLightSwitch` | `G(bArr, 110, 2)` | OK |
| 110 | 4 | 2 | `reversingState` | `G(bArr, 110, 4)` | OK |
| 110 | 6 | 2 | `helpCarState` | `G(bArr, 110, 6)` | OK |
| 111 | 0 | 2 | `constSpeedState` | `G(bArr, 111, 0)` | OK |
| 111 | 2 | 2 | `templeSettingStatus` | `G(bArr, 111, 2)` |  |
| 111 | 6 | 2 | `lightBeltStatus` | `G(bArr, 111, 6)` | OK |
| 112 | 0 | 3 | `lightBeltColor` | `C(bArr, 112, 0)` | OK |
| 112 | 3 | 3 | `batteryChargingLimitValue` | `C(bArr, 112, 3)` | OK |
| 112 | 6 | 2 | `batteryChargingPowerStatus` | `G(bArr, 112, 6)` |  |
| 113 | - | 8 | `batteryChargingPowerValue` | `m(bArr, 113)` | OK |
| 117 | 4 | 2 | `seatHeatSwitchStatus` | `G(bArr, 117, 4)` | OK |
| 117 | 6 | 2 | `seatHeatLevelStatus` | `G(bArr, 117, 6)` | OK |
| 118 | 4 | 2 | `tPowerStatus` | `G(bArr, 118, 4)` |  |
| 118 | 6 | 2 | `customDriveSwitchStatus` | `G(bArr, 118, 6)` |  |
| 119 | - | 8 | `capacitySettingStatus` | `m(bArr, 119)` |  |
| 121 | 0 | 3 | `customDriveLevelStatus` | `C(bArr, 121, 0)` |  |
| 121 | 3 | 2 | `frontCollisionWarning` | `G(bArr, 121, 3)` |  |
| 122 | 0 | 2 | `turnToSoundReminders` | `G(bArr, 122, 0)` |  |
| 122 | 2 | 2 | `welcomeLightStatus` | `G(bArr, 122, 2)` | OK |
| 122 | 6 | 2 | `mechanicalLockDisable` | `G(bArr, 122, 6)` | OK |
| 127 | 0 | 2 | `familyAccountAutoState` | `G(bArr, wk.A1, 0)` |  |
| 127 | 2 | 2 | `fcmRadarEnable` | `G(bArr, wk.A1, 2)` |  |
| 127 | 4 | 2 | `rcwRadarEnable` | `G(bArr, wk.A1, 4)` |  |
| 127 | 6 | 2 | `fcmRadarSwitch` | `G(bArr, wk.A1, 6)` |  |
| 128 | 0 | 2 | `rcwRadarSwitch` | `G(bArr, wk.B1, 0)` |  |
| 128 | 2 | 2 | `bsdRadar` | `G(bArr, wk.B1, 2)` |  |
| 128 | 4 | 2 | `fcwRadarMode` | `G(bArr, wk.B1, 4)` |  |
| 128 | 6 | 2 | `rcwRadarMode` | `G(bArr, wk.B1, 6)` |  |
| 129 | 0 | 2 | `fcwRadarWorking` | `G(bArr, wk.C1, 0)` |  |
| 129 | 2 | 2 | `rcwRadarWorking` | `G(bArr, wk.C1, 2)` |  |
| 129 | 4 | 4 | `vehicleConfigFailureCause` | `d(bArr, wk.C1, 4)` |  |
| 130 | 0 | 3 | `mcuConfigFailureCause` | `C(bArr, 130, 0)` |  |
| 130 | 3 | 3 | `icmConfigFailureCause` | `C(bArr, 130, 3)` |  |
| 130 | 6 | 2 | `vehicleConfigResult` | `G(bArr, 130, 6)` | OK |
| 131 | 0 | 2 | `mcuConfigFailureResult` | `G(bArr, wk.E1, 0)` | OK |
| 131 | 2 | 2 | `icmConfigFailureResult` | `G(bArr, wk.E1, 2)` | OK |
| 131 | 4 | 2 | `almConfigFailureResult` | `G(bArr, wk.E1, 4)` | OK |
| 131 | 6 | 2 | `vehicleConfigStatus` | `G(bArr, wk.E1, 6)` |  |
| 132 | - | 8 | `brightnessAdjustValue` | `m(bArr, wk.F1)` | OK |
| 133 | - | 8 | `autoBleRangingBaseValue` | `m(bArr, wk.G1)` |  |
| 134 | - | 16 | `autoBleRangingEnvironmentalFactor` | `H(bArr, wk.H1, wk.I1)` |  |
| 136 | 0 | 2 | `rangingStatus` | `G(bArr, wk.J1, 0)` |  |
| 136 | 2 | 2 | `quickBrakeLightStatus` | `G(bArr, wk.J1, 2)` | OK |
| 136 | 4 | 2 | `clearBluetoothKey` | `G(bArr, wk.J1, 4)` |  |
| 136 | 4 | 2 | `sleepModeSwitch` | `G(bArr, wk.J1, 4)` |  |
| 136 | 6 | 2 | `longEnduranceStatus` | `G(bArr, wk.J1, 6)` | OK |
| 137 | 0 | 3 | `customizeThrottleSensitivity` | `C(bArr, wk.K1, 0)` |  |
| 137 | 3 | 3 | `customizeEnergyLevel` | `C(bArr, wk.K1, 3)` |  |
| 137 | 6 | 2 | `customizeEnergyState` | `G(bArr, wk.K1, 6)` |  |
| 138 | 4 | 2 | `customizeTcs` | `G(bArr, wk.L1, 4)` |  |
| 142 | 0 | 3 | `bleRangingState` | `C(bArr, wk.P1, 0)` |  |
| 142 | 3 | 2 | `activateX` | `G(bArr, wk.P1, 3)` |  |
| 142 | 5 | 3 | `drivingMemory` | `C(bArr, wk.P1, 5)` |  |
| 143 | 0 | 2 | `cruiseControl` | `G(bArr, wk.Q1, 0)` | OK |
| 143 | 2 | 3 | `primaryCardOneStatus` | `C(bArr, wk.Q1, 2)` |  |
| 143 | 5 | 3 | `primaryCardTwoStatus` | `C(bArr, wk.Q1, 5)` |  |
| 144 | 0 | 3 | `childCardOneStatus` | `C(bArr, 144, 0)` |  |
| 144 | 3 | 3 | `childCardTwoStatus` | `C(bArr, 144, 3)` |  |
| 145 | 0 | 3 | `childCardThreeStatus` | `C(bArr, wk.S1, 0)` |  |
| 145 | 3 | 3 | `childCardFourStatus` | `C(bArr, wk.S1, 3)` |  |
| 145 | 6 | 2 | `ecuType` | `G(bArr, wk.S1, 6)` |  |
| 146 | 0 | 3 | `childCardFiveStatus` | `C(bArr, wk.T1, 0)` |  |
| 146 | 3 | 5 | `simulatedSoundWaveVolumeStatus` | `c(bArr, wk.T1, 3)` | OK |
| 152 | - | 8 | `productModel` | `m(bArr, wk.Z1)` |  |
| 153 | - | 16 | `powerOnPwd` | `H(bArr, wk.a2, wk.b2)` |  |
| 157 | - | 16 | `otaCode` | `H(bArr, wk.e2, wk.f2)` | OK |
| 159 | - | 16 | `calorie` | `H(bArr, wk.g2, wk.h2)` |  |
| 163 | 0 | 2 | `simulatedSoundWaveOnlineStatus` | `G(bArr, wk.k2, 0)` |  |
| 163 | 4 | 2 | `brakePowerDownFunctionStatus` | `G(bArr, wk.k2, 4)` |  |
| 163 | 6 | 2 | `dvrFormatStatus` | `G(bArr, wk.k2, 6)` |  |
| 163 | 6 | 2 | `wifiRestState` | `G(bArr, wk.k2, 6)` |  |
| 164 | - | 24 | `cumulativeCalories` | `D(bArr, wk.l2, wk.m2, wk.n2) (via fD)` |  |
| 167 | - | 24 | `cumulativeCarbonEmissions` | `D(bArr, wk.o2, wk.p2, wk.q2) (via fD2)` |  |
| 170 | 0 | 3 | `tcsWorkMode` | `C(bArr, wk.r2, 0)` | OK |
| 170 | 3 | 2 | `motorAngleMarkerLearningState` | `G(bArr, wk.r2, 3)` |  |
| 171 | 0 | 2 | `motorAngleMarkerLearningSupportState` | `G(bArr, wk.s2, 0)` |  |
| 171 | 2 | 2 | `steepSlopeState` | `G(bArr, wk.s2, 2)` | OK |
| 171 | 4 | 2 | `rampSlopeState` | `G(bArr, wk.s2, 4)` | OK |
| 171 | 6 | 2 | `syncTimeResult` | `G(bArr, wk.s2, 6)` | OK |
| 172 | 0 | 2 | `syncTimeResultStatus` | `G(bArr, wk.t2, 0)` |  |
| 172 | 2 | 3 | `voltageSettingStatus` | `C(bArr, wk.t2, 2)` |  |
| 173 | 0 | 2 | `trackModeStatus` | `G(bArr, wk.u2, 0)` | OK |
| 173 | 2 | 2 | `eleHandleLock` | `G(bArr, wk.u2, 2)` | OK |
| 173 | 4 | 2 | `tricycleLockStat` | `G(bArr, wk.u2, 4)` |  |
| 173 | 6 | 2 | `tricycleLeftDoorStat` | `G(bArr, wk.u2, 6)` |  |
| 174 | 0 | 2 | `tricycleRightDoorStat` | `G(bArr, wk.v2, 0)` |  |
| 174 | 2 | 2 | `customWallpaperFeedback` | `G(bArr, wk.v2, 2)` |  |
| 174 | 4 | 2 | `customSkinFeedback` | `G(bArr, wk.v2, 4)` |  |
| 174 | 6 | 2 | `gearMemorySettingFeedback` | `G(bArr, wk.v2, 6)` |  |

## 4. 缺口清单（188 项，按 offset 排序）

- off=8 bit=6 w=2 **electricScooterLightStatus**  <- `G(bArr, 8, 6)`
- off=8 bit=6 w=2 **eBikeLightStatus**  <- `G(bArr, 8, 6)`
- off=9 bit=- w=16 **accountPermissions**  <- `H(bArr, 9, 0)`
- off=9 bit=5 w=3 **atmosphereShowMode**  <- `C(bArr, 9, 5)`
- off=10 bit=- w=8 **atmosphereRgb1r**  <- `m(bArr, 10)`
- off=10 bit=4 w=4 **electricScooterPowerGear**  <- `d(bArr, 10, 4)`
- off=10 bit=4 w=4 **eBikePowerGear**  <- `d(bArr, 10, 4)`
- off=11 bit=- w=8 **eBikeEMachineryTemp**  <- `q(bArr, 11)`
- off=11 bit=- w=8 **atmosphereRgb1g**  <- `m(bArr, 11)`
- off=11 bit=- w=8 **electricScooterMotorTemperature**  <- `m(bArr, 11) (via iM)`
- off=12 bit=- w=16 **electricScooterMotorPower**  <- `H(bArr, 12, 13)`
- off=12 bit=- w=16 **eBikeEMachineryPower**  <- `H(bArr, 12, 13)`
- off=12 bit=- w=8 **atmosphereRgb1b**  <- `m(bArr, 12)`
- off=13 bit=- w=8 **atmosphereRgb2r**  <- `m(bArr, 13)`
- off=14 bit=- w=16 **electricScooterMotorSpeed**  <- `H(bArr, 14, 15)`
- off=14 bit=- w=16 **eBikeEMachinerySpeed**  <- `H(bArr, 14, 15)`
- off=14 bit=- w=8 **atmosphereRgb2g**  <- `m(bArr, 14)`
- off=15 bit=- w=8 **atmosphereRgb2b**  <- `m(bArr, 15)`
- off=16 bit=- w=16 **electricScooterCyclingPower**  <- `H(bArr, 16, 17) (via fH)`
- off=16 bit=- w=16 **eBikeRidingPower**  <- `H(bArr, 16, 17) (via fH8)`
- off=18 bit=- w=8 **electricScooterPedalFrequency**  <- `m(bArr, 18)`
- off=18 bit=- w=8 **eBikeTapFrequency**  <- `m(bArr, 18)`
- off=19 bit=- w=8 **electricScooterCyclingSingleTimeMin**  <- `m(bArr, 19)`
- off=19 bit=- w=8 **eBikeRidingTimeMin**  <- `m(bArr, 19)`
- off=20 bit=- w=8 **electricScooterCyclingSingleTimeHour**  <- `m(bArr, 20)`
- off=20 bit=- w=8 **eBikeRidingTimeHour**  <- `m(bArr, 20)`
- off=21 bit=2 w=2 **vehicleLockBatteryPlatformStatus**  <- `G(bArr, 21, 2)`
- off=21 bit=2 w=2 **atmosphereColorMode**  <- `G(bArr, 21, 2)`
- off=21 bit=6 w=2 **vehicleFunctionalLimitBatteryStringModificationStatus**  <- `G(bArr, 21, 6)`
- off=22 bit=3 w=3 **bleParingStatus**  <- `C(bArr, 22, 3)`
- off=23 bit=- w=8 **electricScooterCyclingTotalTimeMin**  <- `m(bArr, 23)`
- off=23 bit=- w=8 **eBikeRidingTotalTimeMin**  <- `m(bArr, 23)`
- off=24 bit=- w=16 **electricScooterCyclingTotalTimeHour**  <- `H(bArr, 24)`
- off=24 bit=- w=16 **eBikeRidingTotalTimeHour**  <- `H(bArr, 24, 25)`
- off=26 bit=2 w=2 **pushModeAfterStatus**  <- `G(bArr, 26, 2)`
- off=26 bit=6 w=2 **bleAutoTurnOnOffStatus**  <- `G(bArr, 26, 6)`
- off=27 bit=0 w=3 **bleAutoTurnOnOffGearStatus**  <- `C(bArr, 27, 0)`
- off=27 bit=3 w=2 **withGoHomeStatus**  <- `G(bArr, 27, 3)`
- off=27 bit=5 w=3 **withGoHomeTimeStatus**  <- `C(bArr, 27, 5)`
- off=28 bit=5 w=3 **atmosphereOperationMode**  <- `C(bArr, 28, 5)`
- off=29 bit=2 w=1 **oneKeyEnable**  <- `l(bArr, 29, 2)`
- off=29 bit=3 w=2 **brightnessAdjustSwitch**  <- `G(bArr, 29, 3)`
- off=29 bit=5 w=2 **wifiStatusNew**  <- `G(bArr, 29, 5)`
- off=30 bit=0 w=2 **dvrWifiStatus**  <- `G(bArr, 30, 0)`
- off=30 bit=0 w=2 **wifiP2pStatus**  <- `G(bArr, 30, 0)`
- off=32 bit=0 w=2 **withOnVehicleStatus**  <- `G(bArr, 32, 0)`
- off=32 bit=2 w=3 **withOnVehicleTimeStatus**  <- `C(bArr, 32, 2)`
- off=35 bit=2 w=4 **ambientColor**  <- `d(bArr, 35, 2)`
- off=35 bit=5 w=2 **aplBreathStatus**  <- `G(bArr, 35, 5)`
- off=35 bit=6 w=2 **capacitySwitchStatus**  <- `G(bArr, 35, 6)`
- off=37 bit=4 w=2 **pushModeStatus**  <- `G(bArr, 37, 4)`
- off=38 bit=5 w=2 **brakeModePowerRecoverFunctionStatus**  <- `G(bArr, 38, 5)`
- off=39 bit=0 w=3 **brakeModePowerRecoverGearStatus**  <- `C(bArr, 39, 0)`
- off=39 bit=0 w=3 **almConfigFailureCause**  <- `C(bArr, 39, 0)`
- off=44 bit=- w=16 **actualSpeedOfMotor**  <- `H(bArr, 44, 45) (via iH)`
- off=46 bit=0 w=2 **panelThemeCurrent**  <- `G(bArr, 46, 0)`
- off=46 bit=2 w=2 **panelThemeChangeStatus**  <- `G(bArr, 46, 2)`
- off=46 bit=4 w=2 **rideModeAutoParkingStatus**  <- `G(bArr, 46, 4)`
- off=46 bit=4 w=2 **derivatives**  <- `G(bArr, 46, 4)`
- off=46 bit=4 w=2 **laterIotStatus**  <- `G(bArr, 46, 4)`
- off=47 bit=0 w=6 **rideModeAutoParkingSeconds**  <- `B(bArr, 47, 0)`
- off=47 bit=2 w=2 **otdSwitch**  <- `G(bArr, 47, 2)`
- off=47 bit=4 w=2 **customSoundSwitch**  <- `G(bArr, 47, 4)`
- off=48 bit=0 w=6 **bleKeyAutoOffSeconds**  <- `B(bArr, 48, 0)`
- off=49 bit=0 w=6 **headlightDelayOffSeconds**  <- `B(bArr, 49, 0)`
- off=49 bit=4 w=2 **passwordUnlockSettingResult**  <- `G(bArr, 49, 4)`
- off=49 bit=6 w=2 **alarmRingThemeChangeStatus**  <- `G(bArr, 49, 6)`
- off=50 bit=0 w=2 **alarmRingThemeCurrent**  <- `G(bArr, 50, 0)`
- off=50 bit=2 w=2 **sideBraceRingStatus**  <- `G(bArr, 50, 2)`
- off=50 bit=4 w=2 **squabSensingRingStatus**  <- `G(bArr, 50, 4)`
- off=51 bit=0 w=3 **alarmWarningMode**  <- `C(bArr, 51, 0)`
- off=52 bit=2 w=3 **ODOResidualZeroTimesStatus**  <- `C(bArr, 52, 2)`
- off=53 bit=0 w=2 **remainingMileageDebugStatus**  <- `G(bArr, 53, 0)`
- off=53 bit=2 w=2 **trunkLockStatus**  <- `G(bArr, 53, 2)`
- off=53 bit=6 w=2 **squabLockStatus**  <- `G(bArr, 53, 6)`
- off=54 bit=0 w=2 **squabDoorStatus**  <- `G(bArr, 54, 0)`
- off=54 bit=2 w=2 **batteryTankLockStatus**  <- `G(bArr, 54, 2)`
- off=54 bit=4 w=2 **batteryTankDoorStatus**  <- `G(bArr, 54, 4)`
- off=54 bit=6 w=2 **electronicTapLockSensorStatus**  <- `G(bArr, 54, 6)`
- off=55 bit=0 w=2 **brakeSwitchStatus**  <- `G(bArr, 55, 0)`
- off=55 bit=6 w=2 **addBluetoothKey**  <- `G(bArr, 55, 6)`
- off=56 bit=- w=8 **configCodePart0**  <- `p(bArr, 56)`
- off=56 bit=- w=32 **longitude**  <- `e(bArr, 56, 57, 58, 59) (via dE)`
- off=57 bit=- w=8 **configCodePart1**  <- `p(bArr, 57)`
- off=58 bit=- w=8 **configCodePart2**  <- `p(bArr, 58)`
- off=59 bit=- w=8 **configCodePart3**  <- `p(bArr, 59)`
- off=60 bit=- w=8 **configCodePart4**  <- `p(bArr, 60)`
- off=60 bit=- w=32 **latitude**  <- `e(bArr, 60, 61, 62, 63) (via dE2)`
- off=61 bit=- w=8 **configCodePart5**  <- `p(bArr, 61)`
- off=64 bit=6 w=2 **vehiclePowerStatus**  <- `G(bArr, 64, 6)`
- off=65 bit=0 w=3 **alarmTurnSignalStatus**  <- `C(bArr, 65, 0)`
- off=65 bit=3 w=2 **metricSystemStatus**  <- `G(bArr, 65, 3)`
- off=66 bit=0 w=4 **waringMode**  <- `d(bArr, 66, 0)`
- off=67 bit=- w=16 **remainingMileage**  <- `H(bArr, 67, 68)`
- off=69 bit=- w=32 **currentOdoValue**  <- `e(bArr, 69, 70, 71, 72) (via fE)`
- off=73 bit=- w=8 **totalBatterySoc**  <- `m(bArr, 73)`
- off=73 bit=- w=16 **currentTripValue**  <- `H(bArr, 73, 74) (via fH4)`
- off=74 bit=- w=8 **auxiliaryBattery2Soc**  <- `m(bArr, 74)`
- off=75 bit=- w=16 **currentSpeedValue**  <- `H(bArr, 75, 76) (via fH5)`
- off=78 bit=5 w=2 **whistleMode**  <- `G(bArr, 78, 5)`
- off=79 bit=2 w=3 **nfcWorkMode**  <- `C(bArr, 79, 2)`
- off=79 bit=5 w=3 **nfcLearningCardMode**  <- `C(bArr, 79, 5)`
- off=84 bit=0 w=4 **batteryWorkingStatus**  <- `d(bArr, 84, 0)`
- off=87 bit=- w=8 **pBElectricitySoc**  <- `m(bArr, 87)  [三元: ==-1 或 >200 判无效, ×0.5]`
- off=89 bit=- w=0 **faultCodes**  <- `w(arrayList, faultCodeProtocolVersion2)`
- off=89 bit=5 w=3 **faultCodeProtocolVersion1**  <- `C(bArr, 89, 5)`
- off=91 bit=- w=16 **faultCode0**  <- `J(bArr, 91, 92)`
- off=93 bit=- w=16 **faultCode1**  <- `J(bArr, 93, 94)`
- off=95 bit=- w=16 **faultCode2**  <- `J(bArr, 95, 96)`
- off=97 bit=- w=16 **faultCode3**  <- `J(bArr, 97, 98)`
- off=99 bit=- w=16 **faultCode4**  <- `J(bArr, 99, 100)`
- off=99 bit=- w=8 **faultCode8**  <- `m(bArr, 99)`
- off=100 bit=- w=8 **faultCode9**  <- `m(bArr, 100)`
- off=101 bit=- w=16 **faultCode5**  <- `J(bArr, 101, 102)`
- off=101 bit=- w=8 **faultCode10**  <- `m(bArr, 101)`
- off=102 bit=- w=8 **faultCode11**  <- `m(bArr, 102)`
- off=103 bit=- w=16 **faultCode6**  <- `J(bArr, 103, 104)`
- off=103 bit=- w=8 **faultCode12**  <- `m(bArr, 103)`
- off=104 bit=- w=8 **faultCode13**  <- `m(bArr, 104)`
- off=105 bit=- w=16 **faultCode7**  <- `J(bArr, 105, 106)`
- off=105 bit=- w=8 **faultCode14**  <- `m(bArr, 105)`
- off=106 bit=- w=8 **faultCode15**  <- `m(bArr, 106)`
- off=108 bit=0 w=4 **smartKeysLongClickStatus**  <- `d(bArr, 108, 0)`
- off=108 bit=0 w=4 **customFunctionLong**  <- `d(bArr, 108, 0)`
- off=108 bit=4 w=4 **smartKeysShortClickStatus**  <- `d(bArr, 108, 4)`
- off=108 bit=4 w=4 **customFunctionShort**  <- `d(bArr, 108, 4)`
- off=109 bit=2 w=4 **simulatedSoundWaveModeStatus**  <- `d(bArr, 109, 2)`
- off=111 bit=2 w=2 **templeSettingStatus**  <- `G(bArr, 111, 2)`
- off=112 bit=6 w=2 **batteryChargingPowerStatus**  <- `G(bArr, 112, 6)`
- off=118 bit=4 w=2 **tPowerStatus**  <- `G(bArr, 118, 4)`
- off=118 bit=6 w=2 **customDriveSwitchStatus**  <- `G(bArr, 118, 6)`
- off=119 bit=- w=8 **capacitySettingStatus**  <- `m(bArr, 119)`
- off=121 bit=0 w=3 **customDriveLevelStatus**  <- `C(bArr, 121, 0)`
- off=121 bit=3 w=2 **frontCollisionWarning**  <- `G(bArr, 121, 3)`
- off=122 bit=0 w=2 **turnToSoundReminders**  <- `G(bArr, 122, 0)`
- off=127 bit=0 w=2 **familyAccountAutoState**  <- `G(bArr, wk.A1, 0)`
- off=127 bit=2 w=2 **fcmRadarEnable**  <- `G(bArr, wk.A1, 2)`
- off=127 bit=4 w=2 **rcwRadarEnable**  <- `G(bArr, wk.A1, 4)`
- off=127 bit=6 w=2 **fcmRadarSwitch**  <- `G(bArr, wk.A1, 6)`
- off=128 bit=0 w=2 **rcwRadarSwitch**  <- `G(bArr, wk.B1, 0)`
- off=128 bit=2 w=2 **bsdRadar**  <- `G(bArr, wk.B1, 2)`
- off=128 bit=4 w=2 **fcwRadarMode**  <- `G(bArr, wk.B1, 4)`
- off=128 bit=6 w=2 **rcwRadarMode**  <- `G(bArr, wk.B1, 6)`
- off=129 bit=0 w=2 **fcwRadarWorking**  <- `G(bArr, wk.C1, 0)`
- off=129 bit=2 w=2 **rcwRadarWorking**  <- `G(bArr, wk.C1, 2)`
- off=129 bit=4 w=4 **vehicleConfigFailureCause**  <- `d(bArr, wk.C1, 4)`
- off=130 bit=0 w=3 **mcuConfigFailureCause**  <- `C(bArr, 130, 0)`
- off=130 bit=3 w=3 **icmConfigFailureCause**  <- `C(bArr, 130, 3)`
- off=131 bit=6 w=2 **vehicleConfigStatus**  <- `G(bArr, wk.E1, 6)`
- off=133 bit=- w=8 **autoBleRangingBaseValue**  <- `m(bArr, wk.G1)`
- off=134 bit=- w=16 **autoBleRangingEnvironmentalFactor**  <- `H(bArr, wk.H1, wk.I1)`
- off=136 bit=0 w=2 **rangingStatus**  <- `G(bArr, wk.J1, 0)`
- off=136 bit=4 w=2 **clearBluetoothKey**  <- `G(bArr, wk.J1, 4)`
- off=136 bit=4 w=2 **sleepModeSwitch**  <- `G(bArr, wk.J1, 4)`
- off=137 bit=0 w=3 **customizeThrottleSensitivity**  <- `C(bArr, wk.K1, 0)`
- off=137 bit=3 w=3 **customizeEnergyLevel**  <- `C(bArr, wk.K1, 3)`
- off=137 bit=6 w=2 **customizeEnergyState**  <- `G(bArr, wk.K1, 6)`
- off=138 bit=4 w=2 **customizeTcs**  <- `G(bArr, wk.L1, 4)`
- off=142 bit=0 w=3 **bleRangingState**  <- `C(bArr, wk.P1, 0)`
- off=142 bit=3 w=2 **activateX**  <- `G(bArr, wk.P1, 3)`
- off=142 bit=5 w=3 **drivingMemory**  <- `C(bArr, wk.P1, 5)`
- off=143 bit=2 w=3 **primaryCardOneStatus**  <- `C(bArr, wk.Q1, 2)`
- off=143 bit=5 w=3 **primaryCardTwoStatus**  <- `C(bArr, wk.Q1, 5)`
- off=144 bit=0 w=3 **childCardOneStatus**  <- `C(bArr, 144, 0)`
- off=144 bit=3 w=3 **childCardTwoStatus**  <- `C(bArr, 144, 3)`
- off=145 bit=0 w=3 **childCardThreeStatus**  <- `C(bArr, wk.S1, 0)`
- off=145 bit=3 w=3 **childCardFourStatus**  <- `C(bArr, wk.S1, 3)`
- off=145 bit=6 w=2 **ecuType**  <- `G(bArr, wk.S1, 6)`
- off=146 bit=0 w=3 **childCardFiveStatus**  <- `C(bArr, wk.T1, 0)`
- off=152 bit=- w=8 **productModel**  <- `m(bArr, wk.Z1)`
- off=153 bit=- w=16 **powerOnPwd**  <- `H(bArr, wk.a2, wk.b2)`
- off=159 bit=- w=16 **calorie**  <- `H(bArr, wk.g2, wk.h2)`
- off=163 bit=0 w=2 **simulatedSoundWaveOnlineStatus**  <- `G(bArr, wk.k2, 0)`
- off=163 bit=4 w=2 **brakePowerDownFunctionStatus**  <- `G(bArr, wk.k2, 4)`
- off=163 bit=6 w=2 **dvrFormatStatus**  <- `G(bArr, wk.k2, 6)`
- off=163 bit=6 w=2 **wifiRestState**  <- `G(bArr, wk.k2, 6)`
- off=164 bit=- w=24 **cumulativeCalories**  <- `D(bArr, wk.l2, wk.m2, wk.n2) (via fD)`
- off=167 bit=- w=24 **cumulativeCarbonEmissions**  <- `D(bArr, wk.o2, wk.p2, wk.q2) (via fD2)`
- off=170 bit=3 w=2 **motorAngleMarkerLearningState**  <- `G(bArr, wk.r2, 3)`
- off=171 bit=0 w=2 **motorAngleMarkerLearningSupportState**  <- `G(bArr, wk.s2, 0)`
- off=172 bit=0 w=2 **syncTimeResultStatus**  <- `G(bArr, wk.t2, 0)`
- off=172 bit=2 w=3 **voltageSettingStatus**  <- `C(bArr, wk.t2, 2)`
- off=173 bit=4 w=2 **tricycleLockStat**  <- `G(bArr, wk.u2, 4)`
- off=173 bit=6 w=2 **tricycleLeftDoorStat**  <- `G(bArr, wk.u2, 6)`
- off=174 bit=0 w=2 **tricycleRightDoorStat**  <- `G(bArr, wk.v2, 0)`
- off=174 bit=2 w=2 **customWallpaperFeedback**  <- `G(bArr, wk.v2, 2)`
- off=174 bit=4 w=2 **customSkinFeedback**  <- `G(bArr, wk.v2, 4)`
- off=174 bit=6 w=2 **gearMemorySettingFeedback**  <- `G(bArr, wk.v2, 6)`