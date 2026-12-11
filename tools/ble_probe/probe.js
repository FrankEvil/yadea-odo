'use strict';
/*
 * 运行时读取雅迪官方 App 蓝牙协议库（com.yadea.blecontrol）的真实常量，并调用指令生成 / 校验方法观察输出。
 * 只做反射读取和调用已有方法：不修改 App、不重打包、不脱壳。
 *
 * 阶段（每个阶段单独回传，后面出错不影响前面）：
 *   env      运行环境
 *   loaders  找到加载了协议类的 ClassLoader
 *   classes  已加载的 com.yadea.* 类概况
 *   dump     协议库每个类的：静态字段真实值、实例字段、方法签名、枚举值、Kotlin 元数据
 *   cmds     调用 generateBleCommand / getCheckResult 等方法的输出
 *   strings  com.yadea.* 及蓝牙相关类里长得像 UUID 的静态字符串
 *   uuidscan 进程内存里出现的蓝牙基址 UUID（能找到写在方法体里的字面量）
 */

var BLE = 'com.yadea.blecontrol';
var CM_NAME = BLE + '.data.BleBicycleCommandManager';
var DEVICE_NAME = BLE + '.data.BleDevice';
var UUID_RE = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;

function emit(kind, obj) { obj = obj || {}; obj.kind = kind; send(obj); }
function err(e) { return String((e && e.message) ? e.message : e).slice(0, 300); }
function str(v) {
  if (v === null || v === undefined) return null;
  try { return (typeof v === 'string') ? v : v.toString(); } catch (e) { return '<err ' + err(e) + '>'; }
}
function num(v) { if (typeof v === 'number') return v; try { return parseInt(str(v), 10); } catch (e) { return 0; } }
function jhex(a) {
  var s = '';
  for (var i = 0; i < a.length; i++) { var v = a[i] & 0xff; s += (v < 16 ? '0' : '') + v.toString(16); }
  return s;
}
function isJavaArr(v) { return v !== null && typeof v === 'object' && v.length !== undefined; }
function printable(s) { return s.replace(/[^\x20-\x7e]/g, '.'); }
function hexPattern(s) {
  var p = [];
  for (var i = 0; i < s.length; i++) { var h = s.charCodeAt(i).toString(16); p.push(h.length < 2 ? '0' + h : h); }
  return p.join(' ');
}

/** 入参可能是 java.lang.Class 实例，也可能是类包装器，统一返回类名 */
function classNameOfClass(x) {
  if (x === null || x === undefined) return null;
  if (typeof x === 'string') return x;
  if (typeof x.className === 'string') return x.className;
  try { if (typeof x.getName === 'function') return str(x.getName()); } catch (e) {}
  return '<unknown>';
}

function objInfo(v) {
  if (v === null || v === undefined) return null;
  var cn;
  try { cn = classNameOfClass(v.getClass()); } catch (e) { return { repr: str(v) }; }
  try {
    if (cn === '[B') return { type: 'byte[]', hex: jhex(Java.cast(v, Java.use('[B'))) };
    if (cn.charAt(0) === '[') {
      var a = Java.cast(v, Java.use(cn));
      var items = [], n = Math.min(a.length, 24);
      for (var i = 0; i < n; i++) items.push(str(a[i]));
      return { type: cn, length: a.length, items: items };
    }
    var s = str(v);
    return { type: cn, value: (s === null ? 'null' : s).slice(0, 1500) };
  } catch (e) { return { type: cn, error: err(e) }; }
}

/** 按字段类型读取，基本类型直接取值，避免装箱对象看不清 */
function readField(f, target, type) {
  try {
    switch (type) {
      case 'int': return { type: 'int', value: num(f.getInt(target)) };
      case 'boolean': return { type: 'boolean', value: f.getBoolean(target) === true };
      case 'long': return { type: 'long', value: str(f.getLong(target)) };
      case 'float': return { type: 'float', value: str(f.getFloat(target)) };
      case 'double': return { type: 'double', value: str(f.getDouble(target)) };
      case 'short': return { type: 'short', value: num(f.getShort(target)) };
      case 'byte': return { type: 'byte', value: num(f.getByte(target)) };
      case 'char': return { type: 'char', value: str(f.getChar(target)) };
      default: return objInfo(f.get(target));
    }
  } catch (e) { return { type: type, error: err(e) }; }
}

function dumpClass(clsObj, factory, Modifier) {
  var o = { name: str(clsObj.getName()) };
  try { var sup = clsObj.getSuperclass(); o.superclass = sup ? classNameOfClass(sup) : null; } catch (e) { o.superclass = null; }
  var ifs = clsObj.getInterfaces(), ia = [], i, j;
  for (i = 0; i < ifs.length; i++) ia.push(classNameOfClass(ifs[i]));
  if (ia.length) o.interfaces = ia;

  o.statics = {};
  o.fields = [];
  var fs = clsObj.getDeclaredFields();
  for (i = 0; i < fs.length; i++) {
    var f = fs[i];
    var fname = str(f.getName()), ftype = classNameOfClass(f.getType());
    var mods = num(f.getModifiers());
    var flags = (Modifier.isStatic(mods) ? 'static ' : '') + (Modifier.isFinal(mods) ? 'final ' : '') + (Modifier.isVolatile(mods) ? 'volatile ' : '');
    f.setAccessible(true);
    if (flags.indexOf('static') < 0) { o.fields.push(fname + ':' + ftype + (flags.trim() ? ' [' + flags.trim() + ']' : '')); continue; }
    o.statics[fname] = readField(f, null, ftype);
  }

  // 枚举：每个常量的名字和它自己的字段值
  if (o.superclass === 'java.lang.Enum') {
    o.enumConstants = [];
    try {
      var E = factory.use('java.lang.Enum');
      var cs = clsObj.getEnumConstants();
      for (i = 0; i < cs.length; i++) {
        var c = cs[i], e = { name: str(Java.cast(c, E).name()), fields: {} };
        var cf = clsObj.getDeclaredFields();
        for (j = 0; j < cf.length; j++) {
          var ff = cf[j];
          var m2 = num(ff.getModifiers());
          if (Modifier.isStatic(m2) || ff.isSynthetic()) continue;
          ff.setAccessible(true);
          e.fields[str(ff.getName())] = readField(ff, c, classNameOfClass(ff.getType()));
        }
        o.enumConstants.push(e);
      }
    } catch (e) { o.enumError = err(e); }
  }

  var ms = clsObj.getDeclaredMethods(), ma = [];
  for (i = 0; i < ms.length; i++) {
    var m = ms[i], ps = m.getParameterTypes(), pn = [];
    for (j = 0; j < ps.length; j++) pn.push(classNameOfClass(ps[j]));
    ma.push((Modifier.isStatic(num(m.getModifiers())) ? 'static ' : '') + str(m.getName()) + '(' + pn.join(',') + '):' + classNameOfClass(m.getReturnType()));
  }
  o.methods = ma;

  var ct = clsObj.getDeclaredConstructors(), ca = [];
  for (i = 0; i < ct.length; i++) {
    var ps2 = ct[i].getParameterTypes(), pn2 = [];
    for (j = 0; j < ps2.length; j++) pn2.push(classNameOfClass(ps2[j]));
    ca.push('(' + pn2.join(',') + ')');
  }
  if (ca.length) o.ctors = ca;

  // Kotlin @Metadata：d1 是名字表（原始方法名 / 参数名），d2 是 protobuf 数据
  try {
    var anns = clsObj.getAnnotations();
    for (i = 0; i < anns.length; i++) {
      var atn = classNameOfClass(anns[i].annotationType());
      if (atn !== 'kotlin.Metadata') continue;
      var meta = Java.cast(anns[i], factory.use('kotlin.Metadata'));
      var d1 = meta.d1(), d2 = meta.d2(), a1 = [], a2 = [];
      for (j = 0; j < d1.length; j++) a1.push(printable(str(d1[j])));
      for (j = 0; j < d2.length; j++) a2.push(printable(str(d2[j])));
      o.metadata = { d1: a1, d2: a2 };
    }
  } catch (e) { o.metadataError = err(e); }
  return o;
}

function cmdExperiments(factory, Modifier) {
  var r = {};
  var CM = factory.use(CM_NAME);
  var inst = null;
  try { inst = CM.getInstance.overload().call(CM); r.getInstance = 'ok'; }
  catch (e) { r.getInstanceError = err(e); return r; }

  r.instanceFields = {};
  try {
    var fs = CM.class.getDeclaredFields(), i, f;
    for (i = 0; i < fs.length; i++) {
      f = fs[i];
      if (Modifier.isStatic(num(f.getModifiers()))) continue;
      f.setAccessible(true);
      r.instanceFields[str(f.getName())] = readField(f, inst, classNameOfClass(f.getType()));
    }
  } catch (e) { r.instanceFieldsError = err(e); }

  function call(m, types, args) {
    var fn = CM[m];
    var ov = types ? fn.overload.apply(fn, types) : fn.overload();
    return ov.call.apply(ov, [inst].concat(args || []));
  }
  function rec(label, m, types, args) {
    try { var v = call(m, types, args); r[label] = isJavaArr(v) ? ('hex:' + jhex(v)) : str(v); }
    catch (e) { r[label] = '<err ' + err(e) + '>'; }
  }

  var T3 = ['int', 'int', 'int'];
  var V = [0, 1, 2, 3, 4, 5, 8, 9, 10, 13, 14, 15, 16, 31, 32, 63, 64, 127, 128, 129, 254, 255, 256, 257, 511, 4095, 4096, 32767, 32768, 65535, 65536, 305419896];
  rec('generateBleCommand baseline', 'generateBleCommand', T3, [0, 0, 0]);
  for (i = 0; i < V.length; i++) rec('generateBleCommand a=' + V[i], 'generateBleCommand', T3, [V[i], 0, 0]);
  for (i = 0; i < V.length; i++) rec('generateBleCommand b=' + V[i], 'generateBleCommand', T3, [0, V[i], 0]);
  for (i = 0; i < V.length; i++) rec('generateBleCommand c=' + V[i], 'generateBleCommand', T3, [0, 0, V[i]]);
  rec('generateBleCommand repeat 1', 'generateBleCommand', T3, [13, 1, 2]);
  rec('generateBleCommand repeat 2', 'generateBleCommand', T3, [13, 1, 2]);
  rec('generateBleCommand repeat 3', 'generateBleCommand', T3, [13, 1, 2]);

  var TC = ['int', 'int', 'java.lang.String'];
  rec('generateControlCommand baseline', 'generateControlCommand', TC, [0, 0, '']);
  for (i = 0; i < V.length; i++) rec('generateControlCommand a=' + V[i], 'generateControlCommand', TC, [V[i], 0, '']);
  for (i = 0; i < V.length; i++) rec('generateControlCommand b=' + V[i], 'generateControlCommand', TC, [0, V[i], '']);
  var SS = [null, '00', '01', '0A', '0A0B', '0A0B0C', '0A0B0C0D', 'FF', '0102030405060708', 'A'];
  for (i = 0; i < SS.length; i++) rec('generateControlCommand s=' + SS[i], 'generateControlCommand', TC, [13, 1, SS[i]]);

  try {
    var H = factory.use('java.util.HashMap'), I = factory.use('java.lang.Integer');
    var TM = ['int', 'java.util.HashMap', 'java.lang.String'];
    var mk = function (pairs) { var h = H.$new(); for (var k = 0; k < pairs.length; k++) h.put(pairs[k][0], pairs[k][1]); return h; };
    rec('generateControlCommand(map) empty', 'generateControlCommand', TM, [13, H.$new(), '']);
    rec('generateControlCommand(map) 1->2', 'generateControlCommand', TM, [13, mk([[I.$new(1), I.$new(2)]]), '']);
    rec('generateControlCommand(map) "1"->"2"', 'generateControlCommand', TM, [13, mk([['1', '2']]), '']);
    var TN = ['int', 'java.util.HashMap', 'int'];
    rec('generateMultiBleCommand empty', 'generateMultiBleCommand', TN, [0, H.$new(), 0]);
    rec('generateMultiBleCommand 1->2', 'generateMultiBleCommand', TN, [1, mk([[I.$new(1), I.$new(2)]]), 3]);
  } catch (e) { r.mapTestsError = err(e); }

  var T3S = ['int', 'java.lang.String', 'int'];
  rec('generate3BCommand 0,"",0', 'generate3BCommand', T3S, [0, '', 0]);
  rec('generate3BCommand 13,"",0', 'generate3BCommand', T3S, [13, '', 0]);
  rec('generate3BCommand 1,"A",0', 'generate3BCommand', T3S, [1, 'A', 0]);
  rec('generate3BCommand 1,"414243",1', 'generate3BCommand', T3S, [1, '414243', 1]);
  rec('generate3BCommand 13,"C116652414 35",2', 'generate3BCommand', T3S, [13, 'C116652414 35', 2]);
  rec('generate3BCommand 13,"C10011223344",255', 'generate3BCommand', T3S, [13, 'C10011223344', 255]);
  var T1 = ['int'];
  [0, 1, 2, 13, 255, 256, 65535, -1].forEach(function (v) { rec('generateNearUnlockGradleCommand ' + v, 'generateNearUnlockGradleCommand', T1, [v]); });
  rec('generateBlePairCommand', 'generateBlePairCommand', null, []);
  rec('generateBleExternalCommand 0,"",""', 'generateBleExternalCommand', ['int', 'java.lang.String', 'java.lang.String'], [0, '', '']);
  rec('generateBleExternalCommand 1,"00","11"', 'generateBleExternalCommand', ['int', 'java.lang.String', 'java.lang.String'], [1, '00', '11']);
  rec('generateBleExternalCommand 13,"4142","43444546"', 'generateBleExternalCommand', ['int', 'java.lang.String', 'java.lang.String'], [13, '4142', '43444546']);
  rec('generateBleExternalCommand3E 0,""', 'generateBleExternalCommand3E', ['int', 'java.lang.String'], [0, '']);
  rec('generateBleExternalCommand3E 1,"4142"', 'generateBleExternalCommand3E', ['int', 'java.lang.String'], [1, '4142']);
  rec('generateBleCustomExternalCommand ""', 'generateBleCustomExternalCommand', ['java.lang.String'], ['']);
  rec('generateBleCustomExternalCommand 0A0B0C', 'generateBleCustomExternalCommand', ['java.lang.String'], ['0A0B0C']);
  rec('generatePartsCustomCommand "","",false', 'generatePartsCustomCommand', ['java.lang.String', 'java.lang.String', 'boolean'], ['', '', false]);
  rec('generatePartsCustomCommand "01","0A0B",true', 'generatePartsCustomCommand', ['java.lang.String', 'java.lang.String', 'boolean'], ['01', '0A0B', true]);
  var T2 = ['int', 'int'];
  rec('generateAtmosphereLampCommand 0,0', 'generateAtmosphereLampCommand', T2, [0, 0]);
  rec('generateAtmosphereLampCommand 1,2', 'generateAtmosphereLampCommand', T2, [1, 2]);
  rec('generateAtmosphereLampCommand 255,255', 'generateAtmosphereLampCommand', T2, [255, 255]);
  rec('generateAtmosphereLampCommand 256,256', 'generateAtmosphereLampCommand', T2, [256, 256]);
  var T4 = ['java.lang.String', 'int', 'java.lang.String', 'boolean'];
  rec('generateCustomCommand "",0,"",false', 'generateCustomCommand', T4, ['', 0, '', false]);
  rec('generateCustomCommand "07010D",0,"",false', 'generateCustomCommand', T4, ['07010D', 0, '', false]);
  rec('generateCustomCommand "AA",13,"BB",true', 'generateCustomCommand', T4, ['AA', 13, 'BB', true]);

  // 校验：喂一组有规律的输入，离线再对比出算法
  var TS = ['java.lang.String'];
  ['', '00', '01', '02', '03', '04', '07', '08', '0F', '10', '7F', '80', 'FE', 'FF', '55', 'AA',
   '0000', '0001', '0100', 'FFFF', '0101', '0D07', '070D', '1234', '0801', '0108', '1000', '8000', '0001', 'FF00', '00FF',
   '07010D', '070101', '0A0B0C', '07010D00', '0711', 'AA55', '55AA', '000000', '010101', 'FFFFFF', '01000000', '00000001', '80000000',
   '07010D0102030405'].forEach(function (s) { rec('getCheckResult "' + s + '"', 'getCheckResult', TS, [s]); });

  ['C1:00:11:22:33:44', 'C10011223344', 'AABBCCDDEEFF', 'aabbccddeeff', 'C1:33:64:07:24:4E', '00112233'].forEach(function (s) {
    rec('reverseMacAddress ' + s, 'reverseMacAddress', TS, [s]);
  });
  ['0', '1', '00000000', '11111111', '00000101', '1111111111111111', '101010', '00000001', '10000000', '0000001011111111'].forEach(function (s) {
    rec('binaryString2hexString ' + s, 'binaryString2hexString', TS, [s]);
  });
  [0, 1, 9, 10, 13, 15, 16, 255, 256, 4095, 65535, 65536, 305419896].forEach(function (v) {
    rec('decInt2hexString ' + v, 'decInt2hexString', T1, [v]);
  });

  try {
    rec('getIncreaseByteHexStr initial', 'getIncreaseByteHexStr', null, []);
    r.increaseByteNum = readField(fieldByName(CM.class, 'increaseByteNum'), inst, 'int');
    for (i = 0; i < 3; i++) {
      try { call('increaseControlByte', T1, [0]); } catch (e) { r['increaseControlByte error ' + i] = err(e); break; }
      rec('after increaseControlByte x' + (i + 1), 'getIncreaseByteHexStr', null, []);
    }
    rec('generateBleCommand after increase', 'generateBleCommand', T3, [13, 1, 2]);
  } catch (e) { r.increaseError = err(e); }

  // 版本 / 类型字段对输出有没有影响
  [['setAppType', ['android'], 'android'], ['setAppVersion', ['8.8.14', '88140'], '8.8.14/88140'], ['setBikeBondType', ['0'], '0'], ['setBikeBondType', ['1'], '1']]
    .forEach(function (t) {
      try { CM[t[0]].overload.apply(CM[t[0]], t[1].map(function () { return 'java.lang.String'; })).apply(CM, t[1]); r['after ' + t[0] + '=' + t[2]] = 'hex:' + jhex(call('generateBleCommand', T3, [13, 1, 2])); }
      catch (e) { r['after ' + t[0] + '=' + t[2]] = '<err ' + err(e) + '>'; }
    });
  r.instanceFieldsAfterSetters = {};
  try {
    var fs2 = CM.class.getDeclaredFields();
    for (i = 0; i < fs2.length; i++) {
      f = fs2[i];
      if (Modifier.isStatic(num(f.getModifiers()))) continue;
      f.setAccessible(true);
      r.instanceFieldsAfterSetters[str(f.getName())] = readField(f, inst, classNameOfClass(f.getType()));
    }
  } catch (e) { r.instanceFieldsAfterSettersError = err(e); }

  // BleDevice：密钥是怎么由字段算出来的
  try {
    var D = factory.use(DEVICE_NAME);
    r.BleDeviceCtors = [];
    var ct = D.class.getDeclaredConstructors();
    for (i = 0; i < ct.length; i++) {
      var ps = ct[i].getParameterTypes(), pn = [];
      for (var j = 0; j < ps.length; j++) pn.push(classNameOfClass(ps[j]));
      r.BleDeviceCtors.push('(' + pn.join(',') + ')');
    }
    var d = D.$new();
    var key = function (label) {
      try { r['BleDevice.getKey ' + label] = str(d.getKey()); } catch (e) { r['BleDevice.getKey ' + label] = '<err ' + err(e) + '>'; }
    };
    key('default');
    try { r['BleDevice.getMac default'] = str(d.getMac()); } catch (e) { r['BleDevice.getMac default'] = '<err ' + err(e) + '>'; }
    d.setAppToken('0123456789abcdef'); key('+appToken');
    d.setAuthVersion(1); key('+authVersion=1');
    d.setAuthVersion(2); key('+authVersion=2');
    d.setIsAuthVersion2(true); key('+isAuthVersion2');
    d.setRealMac('C1:00:11:22:33:44'); key('+realMac');
    d.setOtaProtocolVersionName(1); key('+otaProto=1');
    d.setmBleProtocolVersionName(1); key('+bleProto=1');
  } catch (e) { r.BleDeviceError = err(e); }
  return r;
}

function fieldByName(clsObj, name) {
  var fs = clsObj.getDeclaredFields();
  for (var i = 0; i < fs.length; i++) if (str(fs[i].getName()) === name) { fs[i].setAccessible(true); return fs[i]; }
  return null;
}

/** 静态 String 字段里长得像 UUID 的 */
function scanStaticStrings(factory, names, Modifier) {
  var out = { scanned: 0, uuids: [] };
  var cache = {};
  for (var i = 0; i < names.length; i++) {
    var n = names[i], clsObj;
    try { clsObj = factory.use(n).class; } catch (e) { continue; }
    out.scanned++;
    var fs;
    try { fs = clsObj.getDeclaredFields(); } catch (e) { continue; }
    for (var j = 0; j < fs.length; j++) {
      var f = fs[j];
      try {
        if (!Modifier.isStatic(num(f.getModifiers())) || classNameOfClass(f.getType()) !== 'java.lang.String') continue;
        f.setAccessible(true);
        var v = f.get(null);
        if (v === null) continue;
        var s = str(v);
        if (UUID_RE.test(s)) out.uuids.push({ cls: n, field: str(f.getName()), value: s });
      } catch (e) {}
    }
  }
  return out;
}

/** 进程内存里所有带蓝牙基址后缀的 UUID 字符串（含写在方法体里的字面量） */
function uuidScan() {
  var suffixes = ['0000-1000-8000-00805f9b34fb', '0000-1000-8000-00805F9B34FB'];
  var res = { ranges: 0, bytes: 0, skipped: 0, uuids: {} };
  var ranges = Process.enumerateRanges('r--');
  for (var i = 0; i < ranges.length; i++) {
    var r = ranges[i];
    if (r.size > 300 * 1024 * 1024) { res.skipped++; continue; }
    res.ranges++; res.bytes += r.size;
    for (var s = 0; s < suffixes.length; s++) {
      var found;
      try { found = Memory.scanSync(r.base, r.size, hexPattern(suffixes[s])); } catch (e) { continue; }
      for (var j = 0; j < found.length; j++) {
        var pre = '';
        try { pre = found[j].address.sub(9).readUtf8(9); } catch (e) {}
        var full = pre + suffixes[s];
        var key = full.toLowerCase();
        if (!/^[0-9a-f]{8}-/i.test(full)) continue;
        var e2 = res.uuids[key];
        if (!e2) e2 = res.uuids[key] = { uuid: full, count: 0, files: {} };
        e2.count++;
        var fn = r.file ? r.file.path.replace(/^.*\//, '') : 'anon:' + r.protection;
        e2.files[fn] = (e2.files[fn] || 0) + 1;
      }
    }
  }
  return res;
}

setImmediate(function () {
  Java.perform(function () {
    var factory = null, Modifier = null, loader = null;
    try {
      Modifier = Java.use('java.lang.reflect.Modifier');
      var V = Java.use('android.os.Build$VERSION');
      emit('env', { android: str(V.RELEASE.value), sdk: num(V.SDK_INT.value) });

      var loaders = Java.enumerateClassLoadersSync(), desc = [], i;
      for (i = 0; i < loaders.length; i++) {
        var l = loaders[i], d, can = false;
        try { d = str(l.toString()); } catch (e) { d = '<err>'; }
        try { l.loadClass(CM_NAME); can = true; } catch (e) {}
        desc.push({ loader: d.slice(0, 400), hasBle: can });
        if (can && !loader) loader = l;
      }
      emit('loaders', { count: loaders.length, loaders: desc });
      if (!loader) { emit('error', { phase: 'loader', error: '没有能加载 ' + CM_NAME + ' 的 ClassLoader，协议类可能还没被加载' }); emit('done'); return; }
      factory = Java.ClassFactory.get(loader);

      var loaded = Java.enumerateLoadedClassesSync();
      var yadea = [];
      for (i = 0; i < loaded.length; i++) if (loaded[i].indexOf('com.yadea') === 0) yadea.push(loaded[i]);
      var pk = {};
      for (i = 0; i < yadea.length; i++) { var k = yadea[i].split('.').slice(0, 3).join('.'); pk[k] = (pk[k] || 0) + 1; }
      emit('classes', { loadedTotal: loaded.length, yadeaCount: yadea.length, packages: pk });

      var dumps = [];
      for (i = 0; i < yadea.length; i++) {
        if (yadea[i].indexOf(BLE) !== 0) continue;
        try { dumps.push(dumpClass(factory.use(yadea[i]).class, factory, Modifier)); }
        catch (e) { dumps.push({ name: yadea[i], error: err(e) }); }
      }
      emit('dump', { count: dumps.length, classes: dumps });

      try { emit('cmds', cmdExperiments(factory, Modifier)); }
      catch (e) { emit('error', { phase: 'cmds', error: err(e), stack: String(e.stack || '').slice(0, 800) }); }

      try {
        var cand = [], re = /ble|bluetooth|gatt/i;
        for (i = 0; i < loaded.length && cand.length < 1500; i++) {
          if (loaded[i].indexOf('com.yadea') === 0 || re.test(loaded[i])) cand.push(loaded[i]);
        }
        emit('strings', scanStaticStrings(factory, cand, Modifier));
      } catch (e) { emit('error', { phase: 'strings', error: err(e) }); }

      try { emit('uuidscan', uuidScan()); }
      catch (e) { emit('error', { phase: 'uuidscan', error: err(e) }); }
    } catch (e) {
      emit('error', { phase: 'main', error: err(e), stack: String(e.stack || '').slice(0, 800) });
    }
    emit('done');
  });
});
