import com.yadea.odo.core.BleUuid;

import java.util.UUID;

/**
 * 自动挑选服务的规则测试。用到的 UUID 取自 2026-12-10 小米 14 的真实蓝牙日志：
 * 车机、Mac 模拟器、周围常见的设备。
 * 运行：bash tools/ble_uuid_test/run.sh
 */
public class BleUuidTest {

    static final String B = "-0000-1000-8000-00805f9b34fb";
    static int fails = 0;

    static UUID u(String s) { return UUID.fromString(s); }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "  通过  " : "  失败  ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] args) {
        int car = BleUuid.serviceScore(u("e7810bd2" + B));          // 用户自己的车
        int otherCar = BleUuid.serviceScore(u("e7810b92" + B));     // 邻居的车，后几位不同
        int gap = BleUuid.serviceScore(u("00001800" + B));
        int gatt = BleUuid.serviceScore(u("00001801" + B));
        int dis = BleUuid.serviceScore(u("0000180a" + B));
        int hid = BleUuid.serviceScore(u("00001812" + B));
        int battery = BleUuid.serviceScore(u("0000180f" + B));
        int ffe0 = BleUuid.serviceScore(u("0000ffe0" + B));
        int mac128 = BleUuid.serviceScore(u("d0611e78-bbb4-4591-a5f8-487910ae4366"));   // Mac 自带的服务
        int macFcc0 = BleUuid.serviceScore(u("0000fcc0" + B));
        int nordic = BleUuid.serviceScore(u("6e400001-b5a3-f393-e0a9-e50e24dcca9e"));

        System.out.println("服务评分：车 %d，邻居的车 %d，GAP %d，GATT %d，设备信息 %d，HID %d，电池 %d，FFE0 %d，Mac 128 位 %d，FCC0 %d，Nordic %d"
                .formatted(car, otherCar, gap, gatt, dis, hid, battery, ffe0, mac128, macFcc0, nordic));

        check("车机数据服务 E7810BD2 的评分高于其它所有服务", car > Math.max(Math.max(ffe0, mac128), Math.max(macFcc0, nordic)));
        check("另一台车的 E7810B92 同样被识别", otherCar == car);
        check("GAP / GATT / 设备信息 / HID / 电池这些标准服务被排除", gap < 0 && gatt < 0 && dis < 0 && hid < 0 && battery < 0);
        check("常见串口透传服务 FFE0 的评分仅次于车机服务", ffe0 == 100 && ffe0 < car);

        // 真车服务表里还有 TI OAD 服务（2026-12-11 实测），往里面写可能让蓝牙模块进入升级模式，必须排除
        int oad = BleUuid.serviceScore(u("f000ffc0-0451-4000-b000-000000000000"));
        int dfu = BleUuid.serviceScore(u("0000fe59-8e22-4541-9d4c-21edae82ed19"));
        int unknown = BleUuid.serviceScore(u("d0611e78-bbb4-4591-a5f8-487910ae4366"));
        int unknown16 = BleUuid.serviceScore(u("0000fcc0" + B));
        check("TI OAD 固件升级服务被排除", oad < 0);
        check("Nordic Secure DFU 固件升级服务被排除", dfu < 0);
        check("不认识的厂商服务低于自动选择的门槛", unknown < BleUuid.MIN_AUTO_PICK && unknown16 < BleUuid.MIN_AUTO_PICK);
        check("车机服务、FFE0、Nordic UART 都在自动选择的门槛之上", car >= BleUuid.MIN_AUTO_PICK && ffe0 >= BleUuid.MIN_AUTO_PICK && nordic >= BleUuid.MIN_AUTO_PICK);

        UUID wr = u("0000ffe1" + B);
        check("可写 + 可通知的特征：写方向和通知方向都能用",
                BleUuid.charScore(wr, 0x0C | 0x10, true) > 0 && BleUuid.charScore(wr, 0x0C | 0x10, false) > 0);
        check("只读特征不能当写入特征", BleUuid.charScore(u("00002a00" + B), 0x02, true) < 0);
        check("只写特征不能当通知特征", BleUuid.charScore(wr, 0x08, false) < 0);
        check("GATT 服务变更（只指示）能当通知特征", BleUuid.charScore(u("00002a05" + B), 0x20, false) > 0);
        check("通知特征排在指示特征前面",
                BleUuid.charScore(u("0000fff1" + B), 0x10, false) >= BleUuid.charScore(u("00002a05" + B), 0x20, false));
        check("short16 只认蓝牙基址 UUID",
                "ffe1".equals(BleUuid.short16(wr)) && BleUuid.short16(u("e7810bd2" + B)) == null);

        System.out.println(fails == 0 ? "全部通过" : fails + " 项失败");
        System.exit(fails == 0 ? 0 : 1);
    }
}
