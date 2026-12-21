package com.yadea.odo.core;

import org.json.JSONObject;

import java.util.Locale;

/**
 * 车况回包解析。支持两种帧：
 *  - YD 帧：以 ASCII 的 "YD" 开头，177 字节，2026-12-11 在真车上实测到的就是这种。
 *  - 07 帧：以 07 开头，按调试页填的偏移读，是早期按旧版指令集猜的格式，目前没在真车上见到。
 *
 * 两级输出：
 *  1) 结构化快照（里程/电量/续航等，落库）
 *  2) 原始 hex + 字段 JSON（落库备查）
 */
public final class TtpParser {

    /** 这一帧没带的字段：电量、续航、车速都可能没有。显示成「--」，不能当成 0。 */
    public static final double UNKNOWN = -1;

    public static final class Snap {
        public double odo;
        public double soc = UNKNOWN;
        public double range = UNKNOWN;
        public double trip = UNKNOWN;
        public double speed = UNKNOWN;
        public long time;
        public boolean valid;
        public String raw;
        public String json;

        public boolean socKnown() { return soc != UNKNOWN; }
        public boolean rangeKnown() { return range != UNKNOWN; }
        public boolean tripKnown() { return trip != UNKNOWN; }
        public boolean speedKnown() { return speed != UNKNOWN; }
    }

    private TtpParser() {}

    public static String hex(byte[] d) {
        if (d == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.US, "%02X ", b));
        return sb.toString().trim();
    }

    /** 把 "59 44 2A" 这样的十六进制文本还原成字节。遇到认不出的内容就停在那里。 */
    public static byte[] unhex(String s) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        if (s == null) return out.toByteArray();
        for (String p : s.trim().split("\\s+")) {
            if (p.length() != 2) break;
            try { out.write(Integer.parseInt(p, 16)); } catch (Exception e) { break; }
        }
        return out.toByteArray();
    }

    // ==================== YD 帧 ====================

    /** 帧头是不是 ASCII 的 "YD" */
    public static boolean isYdFrame(byte[] d) {
        return d != null && d.length >= 2
                && (d[0] & 0xFF) == Protocol.YD_HEAD0 && (d[1] & 0xFF) == Protocol.YD_HEAD1;
    }

    /** 只接受一帧完整的车况回包：YD | 2A | 数据长度 | 数据 | 校验 | KJ。 */
    public static boolean ydChecksumOk(byte[] d) {
        if (!isYdFrame(d) || d.length != Protocol.YD_LEN
                || (d[2] & 0xFF) != Protocol.YD_STATUS_TYPE || (d[3] & 0xFF) + 7 != d.length
                || (d[d.length - 2] & 0xFF) != Protocol.YD_TAIL0
                || (d[d.length - 1] & 0xFF) != Protocol.YD_TAIL1) return false;
        int sum = 0;
        for (int i = 0; i < Protocol.YD_CHECK_LEN; i++) sum += d[Protocol.YD_CHECK_START + i] & 0xFF;
        return (sum & 0xFF) == (d[Protocol.YD_CHECK_POS] & 0xFF);
    }

    /**
     * 从 YD 帧里读出已知字段，写进 s。只做计算，不依赖 Android，可以在电脑上测。
     *
     * @return 帧校验失败时返回 false（s 不变）；否则返回 true，字段是否可信看 s.valid。
     */
    public static boolean decodeYd(byte[] d, Snap s) {
        if (!ydChecksumOk(d)) return false;
        int socByte = d[Protocol.YD_OFF_SOC] & 0xFF;
        long odo = uintLE(d, Protocol.YD_OFF_ODO, Protocol.YD_LEN_ODO);
        long trip = uintLE(d, Protocol.YD_OFF_TRIP, Protocol.YD_LEN_TRIP);
        long range = uintLE(d, Protocol.YD_OFF_RANGE, Protocol.YD_LEN_RANGE);
        long speed = uintLE(d, Protocol.YD_OFF_SPEED, Protocol.YD_LEN_SPEED);
        // 电量：>200 视为这一帧没带（FF 是常见情形）；有效值 ×0.5，和官方解析一致
        s.soc = socByte > Protocol.YD_SOC_INVALID_ABOVE ? UNKNOWN : socByte / (double) Protocol.YD_SOC_DIV;
        s.odo = odo / 10.0;
        // 单次里程未上报和刚归零是两种状态。
        s.trip = trip == 0xFFFF ? UNKNOWN : trip / 10.0;
        s.range = range == 0xFFFF ? UNKNOWN : range / 10.0;
        s.speed = speed == 0xFFFF ? UNKNOWN : speed / (Protocol.wholeKmh(d) ? 1.0 : 10.0);
        // 数值明显不合理说明字段位置或帧的理解不对，不当有效数据。
        // 总里程是主数据，必须有；电量可以没有。
        s.valid = odo > 0 && odo < 100_000_000L
                && (!s.socKnown() || s.soc <= 100);
        return true;
    }

    /** 老版本可能把整公里时速除以了 10。用校验通过的原帧确认，避免重复换算。 */
    public static double recordedSpeed(String raw, double stored) {
        if (stored <= 0 || raw == null || !raw.startsWith("59 44 ")) return stored;
        byte[] frame = unhex(raw);
        Snap s = new Snap();
        if (!decodeYd(frame, s) || !s.valid || !s.speedKnown() || !Protocol.wholeKmh(frame)) return stored;
        return Math.abs(stored * 10 - s.speed) < 0.001 ? s.speed : stored;
    }

    /** 从 off 起读 len 个字节的无符号小端整数。帧太短时返回 -1。 */
    private static long uintLE(byte[] d, int off, int len) {
        if (off < 0 || d.length < off + len) return -1;
        long v = 0;
        for (int i = len - 1; i >= 0; i--) v = v << 8 | (d[off + i] & 0xFF);
        return v;
    }

    /**
     * 解码 177 字节 YD(2A) 帧中已核实的全部扩展字段，写入 out（纯 Java，无 Android 依赖）。
     * 严格对齐官方 TtpParseUtils(ej6.z) 偏移与全 1 判无效规则：本帧未上报的字段一律不写入。
     */
    public static void decodeExtras(byte[] d, java.util.Map<String, String> out) {
        if (out == null || !ydChecksumOk(d)) return;

        // 1. 版本与硬件识别
        int protoMinor = u8(d, 4), protoMajor = u8(d, 5);
        if (protoMajor >= 0 && protoMinor >= 0) out.put("protocolVersion", protoMajor + "." + protoMinor);
        int swMinor = u8(d, 6), swMajor = u8(d, 7);
        if (swMajor >= 0) out.put("swPrimary", String.valueOf(swMajor));
        if (swMinor >= 0) out.put("swSecondary", String.valueOf(swMinor));
        int cfgMinor = u8(d, 62), cfgMajor = u8(d, 63);
        if (cfgMajor >= 0 && cfgMinor >= 0) out.put("configVersion", cfgMajor + "." + cfgMinor);
        String supplier = asciiRev(d, 147, 5);
        if (supplier != null) out.put("supplierCode", supplier);
        int otaCode = u16Valid(d, 157);
        if (otaCode >= 0) out.put("otaCode", String.valueOf(otaCode));
        // 车机 GPS 坐标（官方 ej6.z 的 longitude/latitude，32 位，单位 1/1800000 度）。
        // 本车无 GPS 模组，这两个位置固定 FF FF FF FF，故无效时不写入。
        long gpsLngRaw = uintLE(d, 56, 4), gpsLatRaw = uintLE(d, 60, 4);
        if (gpsLngRaw >= 0 && gpsLngRaw != 0xFFFFFFFFL)
            out.put("gpsLng", String.format(Locale.US, "%.6f", gpsLngRaw / 1800000.0 - 180.0));
        if (gpsLatRaw >= 0 && gpsLatRaw != 0xFFFFFFFFL)
            out.put("gpsLat", String.format(Locale.US, "%.6f", gpsLatRaw / 1800000.0 - 90.0));

        // 2. 电源、驻车与实时状态（对齐官方 VehicleService：0..7 为已开机，8..16 为已关机）
        int onOff = bits(d, 78, 0, 5);
        if (onOff >= 0) {
            if (onOff <= 7) out.put("onOffStatus", "已开机");
            else if (onOff <= 16) out.put("onOffStatus", "已关机");
            else out.put("onOffStatus", "状态 " + onOff);
        }
        int parking = bits(d, 8, 0, 3);
        if (parking >= 0) {
            switch (parking) {
                case 0: out.put("parking", "已关机 / 撤防"); break;
                case 1: out.put("parking", "设防落锁"); break;
                case 2: out.put("parking", "驻车 (P 档)"); break;
                case 3: out.put("parking", "行驶就绪"); break;
                default: out.put("parking", "状态 " + parking); break;
            }
        }
        int whistle = bits(d, 79, 0, 2);
        if (whistle == 0) out.put("whistleStatus", "空闲");
        else if (whistle == 1) out.put("whistleStatus", "寻车鸣笛中");
        int readyP = bits(d, 50, 6, 2);
        if (readyP == 0) out.put("readyP", "未就绪");
        else if (readyP == 1) out.put("readyP", "就绪");
        int syncTime = meterTimeResult(d);
        if (syncTime == 0) out.put("syncTimeResult", "已同步");
        else if (syncTime == 1) out.put("syncTimeResult", "同步中");
        else if (syncTime == 2) out.put("syncTimeResult", "同步失败");
        // 172 的状态码与 171 的校时结果独立，枚举含义未确认。
        int syncStatus = bits(d, 172, 0, 2);
        if (syncStatus >= 0) out.put("syncTimeResultStatus", String.valueOf(syncStatus));

        // 3. 车身、安防与钥匙
        putSwitch(out, "sideBraceSwitch", bits(d, 37, 0, 2));
        int sideBraceCur = bits(d, 37, 2, 2);
        if (sideBraceCur == 0) out.put("sideBrace", "已收起");
        else if (sideBraceCur == 1) out.put("sideBrace", "已放下");
        int seatSensor = bits(d, 37, 6, 2);
        if (seatSensor == 0) out.put("seatSensor", "未落座");
        else if (seatSensor == 1) out.put("seatSensor", "已落座");
        int trunkDoor = bits(d, 53, 4, 2);
        if (trunkDoor == 0) out.put("trunkDoor", "关闭");
        else if (trunkDoor == 1) out.put("trunkDoor", "打开");
        int tiltWarn = bits(d, 26, 4, 2);
        if (tiltWarn == 0) out.put("tiltWarning", "正常");
        else if (tiltWarn == 1) out.put("tiltWarning", "倾倒报警");

        putSwitch(out, "bleKey", bits(d, 21, 0, 2));
        int bleDist = bits(d, 22, 0, 3);
        if (bleDist >= 0) out.put("bleKeyDistance", bleDist + " 档");
        int offMode = guardModeValue(d);
        if (offMode == 0) out.put("offMode", "关机不设防");
        else if (offMode == 1) out.put("offMode", "关机自动设防");
        else if (offMode >= 0) out.put("offMode", "状态 " + offMode);
        putCode(out, "autoPowerDown", bits(d, 31, 0, 2));
        int pwrDownTime = bits(d, 31, 2, 6);
        if (pwrDownTime >= 0) out.put("autoPowerDownTime", String.valueOf(pwrDownTime));
        putCode(out, "leaveAutoLock", bits(d, 36, 2, 2));
        int lockTime = bits(d, 36, 4, 3);
        if (lockTime >= 0) out.put("leaveAutoLockTime", String.valueOf(lockTime));
        // 偏移 49 仅解析密码解锁（bits 2..3），避免与位重叠的 headlightDelayOffSeconds 冲突
        int pwdUnlock = bits(d, 49, 2, 2);
        if (pwdUnlock == 0) out.put("passwordUnlock", "关");
        else if (pwdUnlock == 1) out.put("passwordUnlock", "开");
        else if (pwdUnlock >= 0) out.put("passwordUnlock", "状态 " + pwdUnlock);
        putCode(out, "passwordUnlockSettingResult", bits(d, 49, 4, 2));
        int realKey = bits(d, 77, 0, 2);
        if (realKey == 0) out.put("realKey", "未插入");
        else if (realKey == 1) out.put("realKey", "已插入");
        int mechLock = bits(d, 122, 6, 2);
        if (mechLock == 0) out.put("mechanicalLock", "允许");
        else if (mechLock == 1) out.put("mechanicalLock", "禁用");
        int handleLock = bits(d, 173, 2, 2);
        if (handleLock == 0) out.put("eleHandleLock", "已解锁");
        else if (handleLock == 1) out.put("eleHandleLock", "已锁止");
        int loss = bits(d, 21, 4, 2);
        if (loss == 0) out.put("reportLoss", "正常");
        else if (loss == 1) out.put("reportLoss", "已挂失");

        putCode(out, "alarmSound", alarmSoundValue(d));
        putCode(out, "alarmWarningMode", bits(d, 51, 0, 3));
        putCode(out, "alarmRingTheme", bits(d, 50, 0, 2));
        putCode(out, "pushModeStatus", bits(d, 37, 4, 2));
        putCode(out, "pushModeAfterStatus", bits(d, 26, 2, 2));
        int sens = bits(d, 28, 2, 3);
        if (sens >= 0) out.put("alarmSensitivity", sens + " 档");
        int vol = alarmVolumeValue(d);
        if (vol >= 0) {
            out.put("alarmVolumeCode", String.valueOf(vol));
            out.put("alarmVolume", vol + " 档");
        }
        putSwitch(out, "iotRemoveAlarm", bits(d, 46, 6, 2));

        // 座舱与网络
        putSwitch(out, "seatPower", bits(d, 47, 6, 2));
        putSwitch(out, "seatHeat", bits(d, 117, 4, 2));
        int seatHeatLv = bits(d, 117, 6, 2);
        if (seatHeatLv >= 0) out.put("seatHeatLevel", seatHeatLv + " 档");
        int gps = bits(d, 55, 4, 2);
        if (gps == 0) out.put("gpsStatus", "未定位");
        else if (gps == 1) out.put("gpsStatus", "已定位");
        int gsm = bits(d, 55, 2, 2);
        if (gsm == 0) out.put("gsmStatus", "离线");
        else if (gsm == 1) out.put("gsmStatus", "在线");
        int wifi = bits(d, 29, 5, 3);
        if (wifi == 0) out.put("wifiStatus", "关");
        else if (wifi == 1) out.put("wifiStatus", "开");

        // 4. 电池与充电
        int socPb = u8(d, Protocol.YD_OFF_SOC);
        if (socPb >= 0 && socPb <= Protocol.YD_SOC_INVALID_ABOVE) {
            out.put("socPB", fmt1(socPb / (double) Protocol.YD_SOC_DIV));
        }
        int socSb = u8(d, 88);
        if (socSb >= 0 && socSb <= Protocol.YD_SOC_INVALID_ABOVE) {
            out.put("socSB", fmt1(socSb / (double) Protocol.YD_SOC_DIV));
        }
        int volt = u16Valid(d, 80);
        if (volt >= 0) out.put("voltage", fmt1(volt * 0.1));
        int curr = u16Valid(d, 82);
        if (curr >= 0) out.put("current", fmt1(curr * 0.1 - 1000.0));
        int busV = u16Valid(d, 40);
        if (busV >= 0) out.put("busbarVoltage", fmt1(busV * 0.1));
        int busC = u16Valid(d, 42);
        if (busC >= 0) out.put("busbarCurrent", fmt1(busC * 0.1 - 500.0));
        int batCnt = bits(d, 66, 4, 4);
        if (batCnt >= 0) out.put("batteryCount", String.valueOf(batCnt));
        int batTemp = u16Valid(d, 155);
        if (batTemp >= 0) out.put("batteryTemperature", fmt1(batTemp * 0.1 - 100.0));
        int batHealth = u8(d, 107);
        if (batHealth >= 0 && batHealth <= 100) out.put("batteryHealth", String.valueOf(batHealth));
        int batBind = bits(d, 110, 0, 2);
        if (batBind == 0) out.put("batteryBind", "未绑定");
        else if (batBind == 1) out.put("batteryBind", "已绑定");
        int batMutual = bits(d, 110, 2, 2);
        if (batMutual == 0) out.put("batteryMutual", "关");
        else if (batMutual == 1) out.put("batteryMutual", "开");
        int chg = bits(d, 84, 4, 3);
        if (chg == 0) out.put("charging", "未充电");
        else if (chg == 1) out.put("charging", "充电中");
        else if (chg == 2) out.put("charging", "已充满");
        int chgPwr = u8(d, 113);
        if (chgPwr >= 0) out.put("chargingPower", (chgPwr * 50) + " W");
        int chgLim = bits(d, 112, 3, 3);
        if (chgLim >= 0) out.put("chargingLimit", String.valueOf(chgLim));
        int fullMin = u16Valid(d, 85);
        if (fullMin >= 0) out.put("fullChargeMin", fullMin + " 分钟");

        // 5. 驾驶与辅助
        int gear = bits(d, 77, 2, 3);
        if (gear >= 0) out.put("gear", String.valueOf(gear));
        int maxSpdCur = u8(d, 34);
        if (maxSpdCur >= 0) out.put("maxSpeedCurrent", String.valueOf(maxSpdCur));
        int maxSpdDef = u8(d, 33);
        if (maxSpdDef >= 0) out.put("maxSpeedDefault", String.valueOf(maxSpdDef));
        int maxSpdMode = bits(d, 32, 6, 2);
        if (maxSpdMode == 0) out.put("maxSpeedMode", "默认");
        else if (maxSpdMode == 1) out.put("maxSpeedMode", "自定义");
        putSwitch(out, "energyRecovery", bits(d, 38, 0, 2));
        int energyLv = bits(d, 38, 2, 3);
        if (energyLv >= 0) out.put("energyLevel", String.valueOf(energyLv));
        // 自定义驾驶配置与当前能量回收状态分开上报。
        putSwitch(out, "customizeEnergyState", bits(d, 137, 6, 2));
        int customEnergyLv = bits(d, 137, 3, 3);
        if (customEnergyLv >= 0) out.put("customizeEnergyLevel", String.valueOf(customEnergyLv));
        int customThrottle = bits(d, 137, 0, 3);
        if (customThrottle >= 0) out.put("customizeThrottleSensitivity", String.valueOf(customThrottle));
        int tcs = tcsWorkModeValue(d);
        if (tcs == 0 || tcs == 1) out.put("tcs", String.valueOf(tcs));
        else if (tcs > 1) out.put("tcs", "模式 " + tcs);
        // customizeTcs 是「自定义 TCS 配置」位（off=138 bit=4 2 位），与上面的实时工作模式 tcsWorkMode 不同
        putCode(out, "customizeTcs", bits(d, 138, 4, 2));
        int abs = bits(d, 109, 6, 2);
        if (abs == 0) out.put("abs", "关");
        else if (abs == 1) out.put("abs", "开");
        int cruise = bits(d, 143, 0, 2);
        if (cruise < 0) cruise = bits(d, 111, 0, 2);
        putSwitch(out, "cruise", cruise);
        putCode(out, "steepSlope", steepSlopeValue(d));
        putCode(out, "rampSlope", rampHoldValue(d));
        putCode(out, "longEndurance", longEnduranceValue(d));
        putSwitch(out, "track", bits(d, 173, 0, 2));
        putSwitch(out, "silent", bits(d, 52, 5, 2));
        putSwitch(out, "reversingSwitch", bits(d, 110, 4, 2));
        putCode(out, "helpCarSwitch", walkAssistValue(d));
        putSwitch(out, "liftSpeedLimit", bits(d, 39, 3, 2));
        putSwitch(out, "removeOverSpeedPrompt", bits(d, 48, 6, 2));
        putCode(out, "soundWave", bits(d, 109, 0, 2));
        int sndVol = bits(d, 146, 3, 5);
        if (sndVol >= 0) out.put("soundVolume", String.valueOf(sndVol));

        // 6. 灯光
        putSwitch(out, "autoHeadlight", autoLightValue(d));
        putSwitch(out, "headlight", bits(d, 64, 0, 2));
        putSwitch(out, "highBeam", bits(d, 64, 2, 2));
        putSwitch(out, "positionLamp", bits(d, 64, 4, 2));
        putSwitch(out, "welcomeLight", bits(d, 122, 2, 2));
        putSwitch(out, "quickBrakeLight", bits(d, 136, 2, 2));
        putSwitch(out, "turnAutoReturn", bits(d, 51, 6, 2));
        int ambient = bits(d, 35, 0, 2);
        if (ambient == 0 || ambient == 1) {
            out.put("ambient", String.valueOf(ambient));
            int ambColor = bits(d, 35, 2, 3);
            if (ambColor >= 0) out.put("ambientColor", String.valueOf(ambColor));
            int ambFreq = bits(d, 36, 0, 2);
            if (ambFreq >= 0) out.put("breathFreq", String.valueOf(ambFreq));
        }
        putSwitch(out, "lightBelt", bits(d, 111, 6, 2));
        int beltColor = bits(d, 112, 0, 3);
        if (beltColor >= 0) out.put("lightBeltColor", String.valueOf(beltColor));
        int bright = u8(d, 132);
        if (bright >= 0) out.put("brightness", String.valueOf(bright));

        // 7. 故障码与配置自检
        int faultCount = bits(d, 89, 0, 5);
        if (faultCount >= 0) {
            out.put("faultCount", String.valueOf(faultCount));
            if (faultCount > 0) {
                int fProto = u8(d, 90);
                if (fProto == 242) {
                    for (int i = 0; i < 8; i++) {
                        int code = ((d[91 + i * 2] & 0xFF) << 8) | (d[92 + i * 2] & 0xFF);
                        if (code != 0 && code != 0xFFFF) {
                            out.put("faultCode" + i, String.format(Locale.US, "0x%04X", code));
                        }
                    }
                } else {
                    for (int i = 0; i < 16; i++) {
                        int code = u8(d, 91 + i);
                        if (code > 0) {
                            out.put("faultCode" + i, String.format(Locale.US, "0x%02X", code));
                        }
                    }
                }
            }
        }
        putCheck(out, "vehicleCheck", bits(d, 130, 6, 2));
        putCheck(out, "mcuCheck", bits(d, 131, 0, 2));
        putCheck(out, "icmCheck", bits(d, 131, 2, 2));
        putCheck(out, "alarmCheck", bits(d, 131, 4, 2));
    }

    static int meterTimeResult(byte[] frame) { return bits(frame, 171, 6, 2); }

    static int autoLightValue(byte[] frame) { return bits(frame, 52, 0, 2); }
    static int alarmVolumeValue(byte[] frame) { return bits(frame, 51, 3, 3); }
    static int tcsWorkModeValue(byte[] frame) { return bits(frame, 170, 0, 3); }
    static int alarmSoundValue(byte[] frame) { return bits(frame, 26, 0, 2); }
    static int guardModeValue(byte[] frame) { return bits(frame, 29, 0, 2); }
    static int longEnduranceValue(byte[] frame) { return bits(frame, 136, 6, 2); }
    static int walkAssistValue(byte[] frame) { return bits(frame, 110, 6, 2); }
    static int steepSlopeValue(byte[] frame) { return bits(frame, 171, 2, 2); }
    static int rampHoldValue(byte[] frame) { return bits(frame, 171, 4, 2); }

    private static int bits(byte[] d, int off, int shift, int width) {
        if (off < 0 || off >= d.length) return -1;
        int mask = (1 << width) - 1;
        int v = ((d[off] & 0xFF) >> shift) & mask;
        return v == mask ? -1 : v;
    }

    private static int u8(byte[] d, int off) {
        if (off < 0 || off >= d.length) return -1;
        int v = d[off] & 0xFF;
        return v == 0xFF ? -1 : v;
    }

    private static int u16Valid(byte[] d, int off) {
        if (off < 0 || off + 1 >= d.length) return -1;
        int v = (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8);
        return v == 0xFFFF ? -1 : v;
    }

    private static String asciiRev(byte[] d, int start, int len) {
        if (start < 0 || start + len > d.length) return null;
        StringBuilder sb = new StringBuilder(len);
        for (int i = start + len - 1; i >= start; i--) {
            int c = d[i] & 0xFF;
            if (c < 0x20 || c > 0x7E) return null;
            sb.append((char) c);
        }
        return sb.toString();
    }

    // 已上报但含义未确认的枚举需要保留，尤其不能把 2 当成关闭。
    private static void putCode(java.util.Map<String, String> out, String key, int v) {
        if (v >= 0) out.put(key, String.valueOf(v));
    }

    private static void putSwitch(java.util.Map<String, String> out, String key, int v) {
        if (v == 0 || v == 1) out.put(key, String.valueOf(v));
    }

    private static void putCheck(java.util.Map<String, String> out, String key, int v) {
        if (v == 0) out.put(key, "正常");
        else if (v == 1) out.put(key, "异常");
    }

    private static String fmt1(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    // ==================== 07 帧（旧格式，按调试页填的偏移读） ====================

    /** 是否为车况回包：帧头 0x07，且指令字节为 0x8D（OFF_CMD = -1 时跳过指令校验） */
    public static boolean isStatusFrame(byte[] d) {
        if (d == null || d.length < 4) return false;
        if ((d[0] & 0xFF) != Protocol.FRAME_HEAD) return false;
        int oc = Protocol.OFF_CMD;
        if (oc < 0) return true;
        return oc < d.length && (d[oc] & 0xFF) == Protocol.CMD_STATUS_RESP;
    }

    /**
     * 解析车况回包。认不出来或解析不出可信数据时返回 null，调用方保留旧值。
     */
    public static Snap parse(byte[] d) {
        if (d == null || d.length < 4) return null;
        Snap s = new Snap();
        JSONObject j = new JSONObject();
        try {
            if (isYdFrame(d)) {
                if (!Protocol.YD_DECODE_ENABLED) return null;   // 交给上层按原始数据返回
                if (!decodeYd(d, s)) return null;
                j.put("frame", "yd");
                j.put("checksum", true);
                j.put("odo", s.odo);
                if (s.tripKnown()) j.put("trip", s.trip);
                if (s.socKnown()) j.put("soc", s.soc);
                if (s.rangeKnown()) j.put("range", s.range);
                if (s.speedKnown()) j.put("speed", s.speed);
                j.put("len", d.length);
            } else if (isStatusFrame(d)) {
                parseLegacy(d, s, j);
            } else {
                return null;
            }
        } catch (Exception ignored) {
            return null;
        }
        s.time = System.currentTimeMillis();
        s.raw = hex(d);
        s.json = j.toString();
        return s.valid ? s : null;
    }

    /** 07 帧：按 Protocol 里可配置的偏移读。取一次本地副本，避免解析中途参数被调试页改掉。 */
    private static void parseLegacy(byte[] d, Snap s, JSONObject j) throws Exception {
        final int offOdo = Protocol.OFF_ODO, offSoc = Protocol.OFF_SOC,
                offRng = Protocol.OFF_RANGE, offTrip = Protocol.OFF_TRIP,
                offSpd = Protocol.OFF_SPEED;
        final double scale = Protocol.SCALE > 0 ? Protocol.SCALE : 10;
        final boolean be = Protocol.BIG_ENDIAN;

        if (offOdo >= 0 && d.length > offOdo + 1) {
            s.odo = u16(d, offOdo, be) / scale;
            j.put("odo", s.odo);
        }
        if (offSoc >= 0 && d.length > offSoc) {
            s.soc = d[offSoc] & 0xFF;
            j.put("soc", s.soc);
        }
        if (offRng >= 0 && d.length > offRng + 1) {
            s.range = u16(d, offRng, be) / scale;
            j.put("range", s.range);
        }
        if (offTrip >= 0 && d.length > offTrip + 1) {
            s.trip = u16(d, offTrip, be) / scale;
            j.put("trip", s.trip);
        }
        if (offSpd >= 0 && d.length > offSpd + 1) {
            s.speed = u16(d, offSpd, be) / scale;
            j.put("speed", s.speed);
        }
        j.put("frame", "07");
        j.put("len", d.length);
        s.valid = s.odo > 0 && (!s.socKnown() || s.soc <= 100);
    }

    /** 解析不出字段时的原始快照：valid=false，只带原始 hex，供落库和调试页展示 */
    public static Snap raw(int receivedBytes, String hexJoined, int packets) {
        Snap s = new Snap();
        s.time = System.currentTimeMillis();
        s.raw = hexJoined;
        s.valid = false;
        JSONObject j = new JSONObject();
        try {
            j.put("len", receivedBytes);
            j.put("packets", packets);
            j.put("parsed", false);
        } catch (Exception ignored) {
        }
        s.json = j.toString();
        return s;
    }

    private static int u16(byte[] d, int off, boolean bigEndian) {
        int a = d[off] & 0xFF, b = d[off + 1] & 0xFF;
        return bigEndian ? (a << 8) | b : (b << 8) | a;
    }
}
