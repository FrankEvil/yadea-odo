package com.yadea.odo.data;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 车况全量数据。用扁平 key-value 存，字段增减不用改类结构。
 * 键名沿用协议字段名（odo / soc / batteryTemperature ...）。
 */
public class TtpData {

    private final Map<String, String> map = new LinkedHashMap<>();
    private long ts;

    public void put(String k, String v) {
        if (k != null && v != null) map.put(k, v);
    }

    public void putNum(String k, double v, int decimals) {
        map.put(k, decimals <= 0
                ? String.valueOf((long) v)
                : String.format(java.util.Locale.US, "%." + decimals + "f", v));
    }

    public String get(String k) { return map.getOrDefault(k, "--"); }

    public String get(String k, String def) { return map.getOrDefault(k, def); }

    /** 车况未报告的开关、档位等保持未知，避免给出默认状态。 */
    public String switchText(String key) {
        String v = get(key);
        if ("1".equals(v) || "true".equalsIgnoreCase(v) || "开".equals(v)) return "开";
        if ("0".equals(v) || "false".equalsIgnoreCase(v) || "关".equals(v)) return "关";
        return "--";
    }

    public String optionText(String key, String... options) {
        if (!has(key)) return "--";
        try {
            int index = Integer.parseInt(get(key));
            return index >= 0 && index < options.length ? options[index] : "--";
        } catch (NumberFormatException e) { return "--"; }
    }

    public double num(String k) {
        try { return Double.parseDouble(get(k, "0")); } catch (Exception e) { return 0; }
    }

    public boolean has(String k) { return map.containsKey(k); }

    /**
     * 关机后立即把电源/驻车状态改为已关机：关机后车机不再回 2A 帧，
     * 不改的话首页胶囊与小部件会一直停在关机前的「已开机 · 行驶中」。
     * @return 是否确实做了修改（原本就不是已开机则不动）
     */
    public boolean markPowerOff() {
        if (!"已开机".equals(get("onOffStatus", ""))) return false;
        put("onOffStatus", "已关机");
        put("parking", "关机自动设防".equals(get("offMode", "")) ? "设防落锁" : "已关机 / 撤防");
        return true;
    }

    public long ts() { return ts; }
    public void ts(long t) { ts = t; }

    public Map<String, String> all() { return map; }

    public String toJson() {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, String> e : map.entrySet()) o.put(e.getKey(), e.getValue());
            o.put("_ts", ts);
        } catch (Exception ignored) {}
        return o.toString();
    }

    public static TtpData fromJson(String s) {
        TtpData d = new TtpData();
        if (s == null || s.isEmpty()) return d;
        try {
            JSONObject o = new JSONObject(s);
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                if ("_ts".equals(k)) d.ts = o.optLong(k);
                else d.map.put(k, o.optString(k, ""));
            }
        } catch (Exception ignored) {}
        return d;
    }
}
