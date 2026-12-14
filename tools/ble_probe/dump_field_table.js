// 目的：官方 App 真的连上真车时，把 177 字节车况包的完整字段表抓下来。
//
// 抓三样：
//   1. b.m(byte[],int[]) / b.l(byte[],int) 的每次调用 —— 位定义 + 结果
//   2. 反射写入的 字段名 -> 值（覆盖 setter 路径）
//   3. Java.choose 枚举活体实体的全部字段（覆盖直接内存写入的路径，最可靠）
//
// 用法：
//   frida -D <设备> -f com.yadea.smartmoto -l dump_field_table.js --no-pause
//   然后在手机上进「爱车」页，等电量/里程刷出来
//   结果自动写到 /sdcard/ttp_table.json

var specCalls = [];
var fieldWrites = {};
var snapshots = [];
var started = false;
var MAXSPEC = 4000;

function safe(fn, d) { try { return fn(); } catch (e) { return d; } }

function readAllFields(obj, limit) {
    var out = {};
    var cls = obj.getClass();
    while (cls !== null) {
        var fs = safe(function () { return cls.getDeclaredFields(); }, []);
        for (var i = 0; i < fs.length; i++) {
            var f = fs[i];
            safe(function () { f.setAccessible(true); });
            var k = cls.getSimpleName() + "#" + f.getName();
            if (out.hasOwnProperty(k)) continue;
            var v = safe(function () { return f.get(obj); }, null);
            out[k] = v === null ? null : String(v);
            if (limit && Object.keys(out).length >= limit) return out;
        }
        cls = safe(function () { return cls.getSuperclass(); }, null);
    }
    return out;
}

function snapshotEntity(name) {
    var found = 0;
    safe(function () {
        Java.choose("com.yadea.blecontrol.entity." + name, {
            onMatch: function (inst) {
                if (found >= 3) return "stop";
                found++;
                var fields = readAllFields(inst, 400);
                snapshots.push({ entity: name, index: found, fields: fields });
            },
            onComplete: function () {}
        });
    });
    return found;
}

function dumpAll() {
    var out = {
        note: "spec=[startSite,endSite,startPosition,endPosition]; snapshots 是活体对象的全字段值",
        specCalls: specCalls,
        fieldWrites: fieldWrites,
        snapshots: snapshots
    };
    safe(function () {
        var f = new File("/sdcard/ttp_table.json", "w");
        f.write(JSON.stringify(out, null, 1));
        f.flush();
        f.close();
    });
    console.log("[+] 写入 /sdcard/ttp_table.json  spec=" + specCalls.length +
                " writes=" + Object.keys(fieldWrites).length +
                " snapshots=" + snapshots.length);
    send({ spec: specCalls.length, writes: Object.keys(fieldWrites).length, snaps: snapshots.length });
}

Java.perform(function () {
    // ---- 1. 位提取器 ----
    ["b"].forEach(function (clsLetter) {
        safe(function () {
            var B = Java.use("com.yadea.blecontrol.control." + clsLetter);
            var m = B.m;
            m.implementation = function (data, spec) {
                var r = m.call(this, data, spec);
                safe(function () {
                    if (specCalls.length < MAXSPEC) {
                        var s = [];
                        for (var i = 0; i < spec.length; i++) s.push(spec[i]);
                        specCalls.push({ fn: "m", spec: s, value: r });
                    }
                });
                return r;
            };
            var l = B.l;
            l.implementation = function (data, pos) {
                var r = l.call(this, data, pos);
                safe(function () {
                    if (specCalls.length < MAXSPEC) specCalls.push({ fn: "l", spec: [pos], value: r });
                });
                return r;
            };
            console.log("[+] b.m / b.l 已挂钩");
        });
    });

    // ---- 2. 反射写入 ----
    var F = Java.use("java.lang.reflect.Field");
    ["setInt", "setFloat", "setLong", "setBoolean", "setDouble", "set"].forEach(function (fn) {
        safe(function () {
            var o = F[fn];
            o.implementation = function (obj, v) {
                safe(function () {
                    var cn = String(this.getDeclaringClass().getName());
                    if (cn.indexOf("blecontrol") >= 0)
                        fieldWrites[cn.split(".").pop() + "#" + this.getName()] = String(v);
                });
                return o.call(this, obj, v);
            };
        });
    });
    console.log("[+] 反射写入已挂钩");

    // ---- 3. 打开官方日志开关（可能本来关着）----
    safe(function () {
        var BL = Java.use("com.yadea.blecontrol.utils.BleAuthLog");
        var inst = BL.a.value;
        if (inst) { inst.p(true); console.log("[+] BleAuthLog 已打开"); }
    });

    // ---- 4. 每 3 秒扫一次活体对象 ----
    setInterval(function () {
        if (specCalls.length > 0 && !started) {
            started = true;
            console.log("[*] 检测到解析，40 秒后落盘");
            setTimeout(dumpAll, 40000);
        }
        if (snapshots.length < 5) {
            var n = 0;
            ["TtpInfo", "ScooterStatusInfo", "BleNotifyEntity", "PanelInfo", "FaultInfo"].forEach(function (e) {
                n += snapshotEntity(e);
            });
            if (n > 0) console.log("[*] 本轮抓到 " + n + " 个活体对象");
        }
    }, 3000);

    setTimeout(dumpAll, 180000);
});