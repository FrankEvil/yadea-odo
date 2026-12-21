import com.yadea.odo.core.SettingComparison;
import com.yadea.odo.core.VehicleCapabilities;
import com.yadea.odo.core.VehicleSettings;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 模拟选项与实车读数分开，避免把状态码、关联字段或缺失值当成已核验的开关。 */
public final class SettingsCatalogTest {
    private static int checks;
    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        VehicleCapabilities bound = new VehicleCapabilities(true, "A209", "Z110109");
        VehicleCapabilities unbound = new VehicleCapabilities(false, "A209", "Z110109");
        VehicleCapabilities unknown = new VehicleCapabilities(true, "A209", "");
        VehicleCapabilities otherModel = new VehicleCapabilities(true, "A210", "Z110109");
        VehicleCapabilities otherFw = new VehicleCapabilities(true, "A209", "Z110110");
        Set<String> titles = new HashSet<>(), groups = new HashSet<>();
        Map<String, String> values = new HashMap<>();
        for (VehicleSettings s : VehicleSettings.values()) {
            groups.add(s.group);
            check(titles.add(s.title), "标题重复");
            check(s.demoOptions().length >= 2, "没有演示选项");
            check(!"关".equals(s.reading(values)), "缺失误判为关");
            boolean readOnlyOnA209 = s == VehicleSettings.PASSWORD || s == VehicleSettings.SHUTDOWN;
            check(readOnlyOnA209 ? !bound.supportsSetting(s) && bound.unavailableReason(s).contains("只读")
                    : bound.supportsSetting(s) && bound.unavailableReason(s).isEmpty(),
                    "A209 已核验 10 项设置可写，密码解锁与离车定时关机保持只读: " + s);
            check(!unbound.supportsSetting(s) && unbound.unavailableReason(s).contains("绑定"), "未绑定无提示");
            check(!unknown.supportsSetting(s) && unknown.unavailableReason(s).contains("固件"), "缺固件无提示");
            check(!otherModel.supportsSetting(s) && otherModel.unavailableReason(s).contains("只读"), "不跨车型");
            check(!otherFw.supportsSetting(s) && otherFw.unavailableReason(s).contains("只读"), "不跨固件");
        }
        check(titles.size() == 12 && groups.size() == 5, "设置项覆盖");
        check(bound.supportsAutoLight() && !unbound.supportsAutoLight()
                && !unknown.supportsAutoLight(), "自动大灯须绑定且固件已确认");
        check(!otherFw.supportsAutoLight() && !otherModel.supportsAutoLight(), "不跨车型固件");
        check(!unbound.description().contains("A209"), "误用旧车型");

        values.put("headlight", "1");
        values.put("alarmVolume", "1 档");
        values.put("soundVolume", "4");
        values.put("leaveAutoLock", "1");
        values.put("syncTimeResult", "已同步");
        values.put("tcs", "1");
        values.put("customizeTcs", "0");
        values.put("longEndurance", "0");
        values.put("passwordUnlock", "状态 2");
        values.put("alarmSound", "1");
        values.put("offMode", "关机自动设防");
        values.put("helpCarSwitch", "1");
        values.put("steepSlope", "0");
        values.put("rampSlope", "0");
        check("未上报".equals(VehicleSettings.LIGHT.reading(values)), "灯光状态误判为自动大灯");
        check("整车待确认".equals(VehicleSettings.VOLUME.reading(values)), "音量混淆");
        check("下电未上报".equals(VehicleSettings.SHUTDOWN.reading(values)), "落锁误判定时关机");
        check("已同步".equals(VehicleSettings.CLOCK.reading(values)), "校时结果误判为开关");
        check("模式 1".equals(VehicleSettings.TCS.reading(values)), "无版本上下文保留 TCS 工作模式码");
        check(VehicleSettings.TCS.details(values).contains("自定义 TCS 配置码  0"), "自定义配置码单列");
        check("模式 1".equals(bound.tcsReading(values)), "缺少协议版本不能套用本车映射");
        check(bound.switchState(VehicleSettings.TCS, values) == null
                && bound.switchState(VehicleSettings.RANGE, values) == null
                && bound.guardMode(values) == -1, "缺少协议版本不能授予开关状态");

        values.put("protocolVersion", "2.26");
        values.put("swPrimary", "1");
        values.put("swSecondary", "9");
        check(bound.volumeLevel(values) == -1, "不能把展示文案和声浪音量当作调节依据");
        values.put("alarmVolumeCode", "1");
        check(bound.volumeLevel(values) == 1 && unknown.volumeLevel(values) == -1
                && unbound.volumeLevel(values) == -1, "音量须绑定且版本匹配");
        values.put("alarmVolumeCode", "3");
        check(bound.volumeLevel(values) == -1, "未知档位不下发");
        values.put("alarmVolumeCode", "1");

        // TCS：0=开，1=关
        check("关".equals(bound.tcsReading(values))
                && Boolean.FALSE.equals(bound.switchState(VehicleSettings.TCS, values)), "实车模式 1 对应关");
        values.put("tcs", "0");
        check("开".equals(bound.tcsReading(values))
                && Boolean.TRUE.equals(bound.switchState(VehicleSettings.TCS, values)), "实车模式 0 对应开");
        check("模式 0".equals(unknown.tcsReading(values))
                && "模式 0".equals(otherModel.tcsReading(values))
                && "模式 0".equals(otherFw.tcsReading(values)), "不跨车型和固件解释 TCS");
        check("未上报".equals(unbound.tcsReading(values)), "解绑不显示缓存");

        // 节能长续航：0=开启长续航，1=关闭（性能模式），2=暂未开放
        check(Boolean.TRUE.equals(bound.switchState(VehicleSettings.RANGE, values))
                && "开".equals(bound.reading(VehicleSettings.RANGE, values)), "长续航状态 0 对应开");
        values.put("longEndurance", "1");
        check(Boolean.FALSE.equals(bound.switchState(VehicleSettings.RANGE, values))
                && "关".equals(bound.reading(VehicleSettings.RANGE, values)), "长续航状态 1 对应关");
        values.put("longEndurance", "2");
        check(bound.switchState(VehicleSettings.RANGE, values) == null
                && "暂未开放".equals(bound.reading(VehicleSettings.RANGE, values)), "长续航状态 2 暂未开放不可写");
        values.put("longEndurance", "0");

        // 报警音、设防模式、助力推行、陡坡缓降、坡道驻停、密码解锁
        check(Boolean.TRUE.equals(bound.switchState(VehicleSettings.ALARM, values)), "报警音开");
        check(bound.guardMode(values) == 1, "关机自动设防映射为 1");
        values.put("offMode", "关机不设防");
        check(bound.guardMode(values) == 0, "关机不设防映射为 0");
        check(Boolean.TRUE.equals(bound.switchState(VehicleSettings.WALK, values)), "助力推行开");
        check(Boolean.FALSE.equals(bound.switchState(VehicleSettings.DESCENT, values)), "陡坡缓降关");
        check(Boolean.FALSE.equals(bound.switchState(VehicleSettings.HOLD, values)), "坡道驻停关");
        check("已关闭（状态 2）".equals(bound.reading(VehicleSettings.PASSWORD, values)), "本车密码解锁状态 2 显示已关闭");
        check("状态 2".equals(otherModel.reading(VehicleSettings.PASSWORD, values)), "跨车型不套用密码解锁状态 2");

        values.put("swSecondary", "10");
        check(bound.volumeLevel(values) == -1 && bound.guardMode(values) == -1
                && bound.switchState(VehicleSettings.TCS, values) == null, "不同车机版本不能调节设置");
        check("模式 0".equals(bound.tcsReading(values)), "车机版本变更后只显示原码");
        values.put("swSecondary", "9");
        values.put("tcs", "模式 2");
        check("模式 2".equals(bound.tcsReading(values))
                && bound.switchState(VehicleSettings.TCS, values) == null, "未知工作模式保留原码且不可写");
        values.remove("tcs");
        check("未上报".equals(bound.tcsReading(values)), "不拿自定义码代替缺报");
        values.put("tcs", "1");
        check("状态 0".equals(VehicleSettings.RANGE.reading(values)), "通用静态读取保留原始状态码");
        check("状态 2".equals(VehicleSettings.PASSWORD.reading(values)), "未知枚举不丢失");

        values.put("autoHeadlight", "0");
        check("关".equals(VehicleSettings.LIGHT.reading(values))
                && Boolean.FALSE.equals(bound.switchState(VehicleSettings.LIGHT, values)), "真实设置关");
        values.put("autoHeadlight", "1");
        check("开".equals(VehicleSettings.LIGHT.reading(values))
                && Boolean.TRUE.equals(bound.switchState(VehicleSettings.LIGHT, values)), "真实设置开");
        check(bound.supportsMeterTime() && !unbound.supportsMeterTime() && !unknown.supportsMeterTime(), "校时限定车型");
        check(VehicleSettings.VOLUME.details(values).contains("报警音量  1 档")
                && VehicleSettings.VOLUME.details(values).contains("模拟声浪音量  4"), "音量分项");

        values.put("autoPowerDown", "1");
        values.put("autoPowerDownTime", "10");
        values.put("leaveAutoLockTime", "3");
        check("下电 开".equals(VehicleSettings.SHUTDOWN.reading(values))
                && VehicleSettings.SHUTDOWN.details(values).contains("下电延时编码  10")
                && VehicleSettings.SHUTDOWN.details(values).contains("落锁延时编码  3"), "延时编码分项");
        values.put("helpCarSwitch", "2");
        check("状态 2".equals(VehicleSettings.WALK.reading(values))
                && bound.switchState(VehicleSettings.WALK, values) == null, "未知码不能丢失或下发");
        values.put("longEndurance", "状态 2");
        check("状态 2".equals(VehicleSettings.RANGE.reading(values)), "枚举前缀不重复");

        SettingComparison comparison = new SettingComparison("A", 100L, values);
        values.put("alarmVolume", "2 档");
        values.remove("helpCarSwitch");
        values.put("rampSlope", "1");
        check(comparison.compare("B", 500L, values) == null, "切车不比较");
        check(comparison.compare("A", 99L, values) == null, "旧读数不比较");
        String diff = comparison.compare("A", 500L, values);
        check(diff.contains("1 档 → 2 档") && !diff.contains("推行") && diff.contains("坡道驻停  关 → 开"),
                "对比只使用完整的成对数据");
        System.out.println("SettingsCatalogTest PASS (" + checks + " checks)");
    }
}
