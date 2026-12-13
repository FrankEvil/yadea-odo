# 抓官方 App 的字段表（需要 root 手机）

## 为什么需要 root 手机

官方 App 的 360 加固是**抽取式**：dex 头部被抹掉，只把 code item 分散解密到 ART 内部。
已经验证过：

- 磁盘上找不到任何 dex / oat / vdex（`.jiagu` 目录里只有 `libjiagu_64.so`）
- 进程内存里扫 `dex\n035` 魔数，1760 个可读段命中 0 次
- 从 `art::ClassLinker::DefineClass` 拿到的 `DexFile&`，其 `begin_` 指向的内存也没有 dex 魔数

所以**不存在一次性 dump 出完整 dex 的办法**。

但不需要 dex：字段表在解析时会以「位定义 + 数值」的形式全部出现一次。
只要在官方 App **真的连上真车**的那一刻挂上 hook，就能一次抓全。

## 准备

1. 一台能 root 的安卓机（Pixel / 小米解 BL 锁 / 一加等），Android 8 以上
2. 手机上装官方 App，登录、绑定车辆，确认平时能正常连车
3. frida-server 对应 arm64 版本，推到 `/data/local/tmp` 并启动
4. 电脑上 `pip install frida-tools`

## 操作

```bash
# 1. 确认 frida 连得上
frida-ps -U | head

# 2. 脚本注入并启动官方 App（二选一）
frida -U -f com.yadea.smartmoto -l tools/ble_probe/dump_field_table.js --no-pause
#   或先手动打开 App，再附加
frida -U -n com.yadea.smartmoto -l tools/ble_probe/dump_field_table.js

# 3. 在官方 App 里进入「爱车」页，等车况刷新出来（能看到电量、里程）
#    脚本检测到解析开始后，会等 40 秒再落盘

# 4. 取结果
adb pull /sdcard/ttp_table.json
```

## 产出

`ttp_table.json` 三个部分：

| 字段 | 内容 |
|---|---|
| `specCalls` | 每次位提取的 `[startSite, endSite, startPosition, endPosition]` 和取到的值 |
| `fieldWrites` | 反射写入的「类名#字段名 → 值」，这就是字段表的另一半 |
| `ttpToString` | TtpInfo 的完整文本输出，可直接对照 |

把 `specCalls` 和 `fieldWrites` 按调用顺序对齐，就能得到
「字段名 → 位偏移 → 原始值 → 换算系数」的完整映射。

## 如果暂时没有 root 手机

退而求其次：在车旁做受控抓帧（静止 / 骑行 / 充电各一次，每次记录仪表读数），
用 `tools/frame_analyzer.py` 自动定位字段。这条路不需要 root，但每去一次只能解出几个字段。
