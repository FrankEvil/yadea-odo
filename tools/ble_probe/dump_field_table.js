// 目的：在「官方 App 真的连上真车」的那一刻，把车况包的完整字段表抓下来。
//
// 原理：
//   官方 SDK 解析 177 字节车况包时，会用 b.m(byte[], int[]) 这个位提取器按「字段定义」逐字段取值，
//   并通过反射写入 TtpInfo 的 298 个字段。只要把这两处都 hook 住，
//   一次解析就能得到「字段名 → 位偏移 → 原始值」，也就是完整的字段表。
//
// 用法（需要一台已 root、能连真车的安卓机）：
//   1. 手机装官方 App，登录并绑定车辆，确认能正常连车
//   2. 推 frida-server 到手机上并启动
//   3. frida -U -f com.yadea.smartmoto -l dump_field_table.js --no-pause
//      （或先手动打开官方 App，再 frida -U -n com.yadea.smartmoto -l dump_field_table.js）
//   4. 在官方 App 里进入爱车页，等车况刷新出来
//   5. 脚本会自动把结果写到 /sdcard/ttp_table.json
//
// 注意：不要只订阅通知就完事，要让官方 App 真正收到车况包（页面显示电量/里程）。

var hits = [];        // b.m 的 (spec, value)
var fields = {};      // 反射写入的 字段名 -> 值
var ttpDump = null;   // TtpInfo.toString()
var started = false;

function dump() {
    var out = {
        note: "TtpInfo 字段表：spec=[startSite,endSite,startPosition,endPosition]",
        specCalls: hits,
        fieldWrites: fields,
        ttpToString: ttpDump
    };
    var path = "/sdcard/ttp_table.json";
    try {
        var f = new File(path, "w");
        f.write(JSON.stringify(out, null, 1));
        f.flush();
        f.close();
        console.log("[+] 已写入 " + path);
    } catch (e) {
        console.log("[-] 写文件失败: " + e);
    }
    console.log("[*] spec 命中 " + hits.length + " 条，字段写入 " + Object.keys(fields).length + " 个");
    send(out);
}

Java.perform(function () {
    // ---- 1. 位提取器 b.m(byte[], int[]) ----
    try {
        var B = Java.use("com.yadea.blecontrol.control.b");
        var m = B.m;
        m.implementation = function (data, spec) {
            var r = m.call(this, data, spec);
            try {
                var s = [];
                for (var i = 0; i < spec.length; i++) s.push(spec[i]);
                if (hits.length < 2000) hits.push({ spec: s, value: r });
            } catch (e) {}
            return r;
        };
        console.log("[+] b.m 已挂钩");
    } catch (e) { console.log("[-] b.m 挂钩失败: " + e); }

    // ---- 2. 单字节提取器 b.l(byte[], int) ----
    try {
        var B2 = Java.use("com.yadea.blecontrol.control.b");
        var l = B2.l;
        l.implementation = function (data, pos) {
            var r = l.call(this, data, pos);
            try {
                if (hits.length < 2000) hits.push({ spec: ["l", pos], value: r });
            } catch (e) {}
            return r;
        };
        console.log("[+] b.l 已挂钩");
    } catch (e) { console.log("[-] b.l 挂钩失败: " + e); }

    // ---- 3. 反射写入（TtpInfo 没有 setter，字段只能靠反射写）----
    var F = Java.use("java.lang.reflect.Field");
    ["setInt", "setFloat", "setLong", "setBoolean", "setDouble", "set"].forEach(function (fn) {
        try {
            var o = F[fn];
            o.implementation = function (obj, v) {
                try {
                    var cn = String(this.getDeclaringClass().getName());
                    if (cn.indexOf("blecontrol") >= 0) {
                        fields[cn.split(".").pop() + "#" + this.getName()] = String(v);
                    }
                } catch (e) {}
                return o.call(this, obj, v);
            };
        } catch (e) {}
    });
    console.log("[+] 反射写入已挂钩");

    // ---- 4. TtpInfo.toString（很多实体类重写了它，能直接拿到可读的字段值）----
    ["TtpInfo", "ScooterStatusInfo", "PanelInfo", "FaultInfo", "BleNotifyEntity"].forEach(function (cls) {
        try {
            var T = Java.use("com.yadea.blecontrol.entity." + cls);
            var ts = T.toString;
            ts.implementation = function () {
                var r = ts.call(this);
                if (cls === "TtpInfo" && !ttpDump) ttpDump = String(r);
                return r;
            };
        } catch (e) {}
    });
    console.log("[+] 实体 toString 已挂钩");

    // ---- 5. 收到第一包后 40 秒自动落盘 ----
    try {
        var BL = Java.use("com.yadea.blecontrol.utils.BleAuthLog");
        var inst = BL.a.value;
        if (inst) { inst.p(true); console.log("[+] 已打开 BleAuthLog"); }
    } catch (e) {}

    setInterval(function () {
        if (hits.length > 0 && !started) {
            started = true;
            console.log("[*] 检测到解析开始，40 秒后落盘");
            setTimeout(dump, 40000);
        }
    }, 2000);

    setTimeout(dump, 180000);
});
