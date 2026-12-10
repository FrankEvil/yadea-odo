package com.yadea.odo.core;

import com.yadea.odo.data.TtpData;

/** 联调前的界面预览数据，数值取自真实车型的合理范围。 */
public final class MockData {

    public static TtpData build() {
        TtpData d = new TtpData();
        long now = System.currentTimeMillis();
        d.ts(now);

        // 里程
        d.put("odo", "1234.5");
        d.put("trip", "12.3");
        d.put("range", "62");
        d.put("speed", "0");
        d.put("rideMinutes", "32");
        d.put("calorie", "180");

        // 电池
        d.put("soc", "78");
        d.put("socPB", "78");
        d.put("socSB", "74");
        d.put("voltage", "51.2");
        d.put("current", "8.3");
        d.put("busbarVoltage", "51.2");
        d.put("busbarCurrent", "8.3");
        d.put("batteryCount", "2");
        d.put("batteryTemperature", "32.5");
        d.put("batteryHealth", "96");
        d.put("batteryMutual", "正常");
        d.put("batteryBind", "已绑定");
        d.put("charging", "未充电");
        d.put("chargingPower", "--");
        d.put("chargingLimit", "100%");
        d.put("fullChargeMin", "--");

        // 保护
        d.put("protectOverVoltage", "正常");
        d.put("protectUnderVoltage", "正常");
        d.put("protectOverCurrent", "正常");
        d.put("protectOverTemp", "正常");
        d.put("protectLowTemp", "正常");
        d.put("protectShort", "正常");
        d.put("protectChargeMos", "正常");
        d.put("protectDischargeMos", "正常");

        // 灯光
        d.put("headlight", "1");
        d.put("positionLamp", "1");
        d.put("highBeam", "0");
        d.put("welcomeLight", "1");
        d.put("quickBrakeLight", "1");
        d.put("turnAutoReturn", "1");
        d.put("headlightDelay", "1");
        d.put("ambient", "1");
        d.put("ambientMode", "1");
        d.put("breathFreq", "1");
        d.put("ambientColor", "橙色");
        d.put("lightBelt", "1");
        d.put("lightBeltColor", "蓝色");
        d.put("brightness", "70%");

        // 驾驶
        d.put("driveMode", "1");
        d.put("gear", "1");
        d.put("gearMemory", "1");
        d.put("maxSpeedCurrent", "25");
        d.put("maxSpeedDefault", "25");
        d.put("maxSpeedMode", "普通");
        d.put("energyRecovery", "1");
        d.put("energyLevel", "1");
        d.put("tcs", "1");
        d.put("abs", "支持");
        d.put("cruise", "0");
        d.put("rampAssist", "就绪");
        d.put("longEndurance", "0");
        d.put("track", "0");
        d.put("silent", "0");
        d.put("reversing", "0");
        d.put("soundWave", "0");
        d.put("soundVolume", "40%");

        // 车辆状态
        d.put("parking", "已驻车");
        d.put("readyP", "就绪");
        d.put("sideBrace", "放下");
        d.put("seatSensor", "已闭合");
        d.put("trunkDoor", "已锁");
        d.put("tilt", "正常");
        d.put("tiltWarning", "未触发");
        d.put("mechanicalLock", "启用");
        d.put("eleHandleLock", "已锁");
        d.put("passwordUnlock", "未设置");
        d.put("leaveAutoLock", "1");
        d.put("reportLoss", "正常");
        d.put("seatPower", "0");
        d.put("seatHeat", "0");
        d.put("seatHeatLevel", "--");
        d.put("gpsStatus", "● 已定位");
        d.put("gsmStatus", "未配备");
        d.put("wifiStatus", "○ 关闭");
        d.put("iotStatus", "未配备");

        // 故障
        d.put("faultCount", "0");
        for (int i = 0; i < 16; i++) d.put("faultCode" + i, "0x00");
        d.put("bmsCheck", "● 正常");
        d.put("mcuCheck", "● 正常");
        d.put("icmCheck", "● 正常");
        d.put("vehicleCheck", "● 正常");
        d.put("alarmCheck", "● 正常");
        d.put("swPrimary", "1.2.3");
        d.put("swSecondary", "1.2.4");
        d.put("protocolVersion", "2.1");
        d.put("configVersion", "5.1");

        // 统计
        d.put("ridingTotal", "86 小时 32 分");
        d.put("calorieTotal", "12,480 kcal");
        d.put("carbonTotal", "98.6 kg");

        // 车辆
        d.put("vin", "YD00112233****");
        d.put("modelName", "G26II-M");
        d.put("productModel", "C046-0P01ECD");

        return d;
    }

    private MockData() {}
}
