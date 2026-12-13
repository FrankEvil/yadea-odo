// 雅迪车机 BLE 模拟器：让 Mac 冒充车，验证 App 的连接 -> 订阅 -> 发指令 -> 收包 -> 解析 -> 落库 全链路。
//
// 编译：bash tools/car_sim/build.sh
// 运行：/tmp/yadea_carsim [--name YD-SIM] [--split] [--silent]
//   --split   车况包拆成两个通知发送（测试 App 拼包）
//   --silent  收到指令不回包（测试超时提示）
//   --dual    再发布一个服务 FFF0（特征 FFF1）：FFE0 收到查询不回包，FFF0 才回。
//             用来验证 App 在候选服务不止一个时会逐个试探。
//
// 模拟器专用服务 FFE0、特征 FFE1（写 + 通知）。
// 说明：真车广播的服务是 32 位 UUID E7810BD2（不同车后几位不同），但苹果的蓝牙只能广播 16 位或
// 完整 128 位的服务 UUID，广播不了 32 位的。所以模拟器只能验证连接流程；
// 「优先选 E781 服务」那条规则由 tools/ble_uuid_test 在电脑上验证。
// 收到 07 01 0D 时回车况包（13 字节，大端）：
//   [0]=07 [1]=0C [2]=8D [3..4]=ODO*10 [5]=SOC [6..7]=续航*10 [8..9]=本次里程*10 [10..11]=速度*10 [12]=前 12 字节异或
// 对应 App 调试页参数：指令下标 2，ODO 3，SOC 5，续航 6，本次里程 8，速度 10，缩放 10，大端。
// 收到其它 07 01 XX 时回执 07 01 (XX|0x80) 00。

import Foundation
import CoreBluetooth

let SVC = CBUUID(string: "FFE0")
let CHR = CBUUID(string: "FFE1")
let SVC2 = CBUUID(string: "FFF0")
let CHR2 = CBUUID(string: "FFF1")

func hex(_ d: Data) -> String { d.map { String(format: "%02X", $0) }.joined(separator: " ") }
let tsFmt: DateFormatter = { let f = DateFormatter(); f.dateFormat = "HH:mm:ss.SSS"; return f }()
func log(_ s: String) { print("\(tsFmt.string(from: Date())) \(s)"); fflush(stdout) }

final class Sim: NSObject, CBPeripheralManagerDelegate {
    var pm: CBPeripheralManager!
    var ch: CBMutableCharacteristic!
    var ch2: CBMutableCharacteristic!
    let name: String
    let split: Bool
    let silent: Bool
    let dual: Bool
    var odo: UInt16 = 12345   // 1234.5 km
    var soc: UInt8 = 78
    var range: UInt16 = 620   // 62.0 km
    var trip: UInt16 = 123    // 12.3 km
    var speed: UInt16 = 0
    var queue: [(Data, CBMutableCharacteristic)] = []
    var last = Data()

    init(name: String, split: Bool, silent: Bool, dual: Bool) {
        self.name = name; self.split = split; self.silent = silent; self.dual = dual
        super.init()
        pm = CBPeripheralManager(delegate: self, queue: nil)
    }

    func peripheralManagerDidUpdateState(_ p: CBPeripheralManager) {
        let names = [0: "unknown", 1: "resetting", 2: "unsupported", 3: "unauthorized", 4: "poweredOff", 5: "poweredOn"]
        log("蓝牙状态 \(names[p.state.rawValue] ?? "?")")
        if p.state == .unauthorized { log("没有蓝牙权限：系统设置 → 隐私与安全性 → 蓝牙，允许启动本程序的 App") }
        guard p.state == .poweredOn else { return }
        ch = CBMutableCharacteristic(type: CHR,
                                     properties: [.write, .writeWithoutResponse, .notify, .read],
                                     value: nil, permissions: [.writeable, .readable])
        let s = CBMutableService(type: SVC, primary: true)
        s.characteristics = [ch]
        var services = [s]
        if dual {
            ch2 = CBMutableCharacteristic(type: CHR2,
                                         properties: [.write, .writeWithoutResponse, .notify, .read],
                                         value: nil, permissions: [.writeable, .readable])
            let s2 = CBMutableService(type: SVC2, primary: true)
            s2.characteristics = [ch2]
            services.append(s2)
        }
        // 说明：真车上还有蓝牙标准的「设备信息」服务（0x180A），App 会从里面读型号、序列号、版本。
        // 这里没法模拟：macOS 不允许外设发布这个服务（添加时报「The specified UUID is not allowed」），
        // 所以 App 读车辆信息这一步只能在真车上验证。
        p.removeAllServices()
        for x in services { p.add(x) }
    }

    func peripheralManager(_ p: CBPeripheralManager, didAdd s: CBService, error: Error?) {
        if let e = error { log("添加服务失败 \(e)"); return }
        p.startAdvertising([CBAdvertisementDataLocalNameKey: name,
                            CBAdvertisementDataServiceUUIDsKey: dual ? [SVC, SVC2] : [SVC]])
    }

    func peripheralManagerDidStartAdvertising(_ p: CBPeripheralManager, error: Error?) {
        if let e = error { log("广播失败 \(e)") } else {
            log("开始广播 name=\(name) 服务 FFE0/FFE1 dual=\(dual)（dual 时另有 FFF0/FFF1，只有它回包） split=\(split) silent=\(silent)")
        }
    }

    func peripheralManager(_ p: CBPeripheralManager, central: CBCentral, didSubscribeTo c: CBCharacteristic) {
        log("手机已订阅 特征 …\(c.uuid.uuidString.suffix(4)) maxLen=\(central.maximumUpdateValueLength)")
    }

    func peripheralManager(_ p: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom c: CBCharacteristic) {
        log("手机取消订阅（断开）")
    }

    func peripheralManager(_ p: CBPeripheralManager, didReceiveRead r: CBATTRequest) {
        r.value = last
        p.respond(to: r, withResult: .success)
        log("手机读取特征 -> \(hex(last))")
    }

    func peripheralManager(_ p: CBPeripheralManager, didReceiveWrite reqs: [CBATTRequest]) {
        for r in reqs {
            let v = r.value ?? Data()
            log("收到写入 \(hex(v)) 到特征 …\(r.characteristic.uuid.uuidString.suffix(4))")
            handle(v, on: r.characteristic)
        }
        if let first = reqs.first { p.respond(to: first, withResult: .success) }
    }

    func handle(_ v: Data, on c: CBCharacteristic) {
        let b = [UInt8](v)
        guard b.count >= 3, b[0] == 0x07, b[1] == 0x01 else { log("未知指令，忽略"); return }
        if silent { log("静默模式，不回包"); return }
        // dual 模式下 FFE0 模拟真车上不回包的那个服务，回包只从 FFF1 发
        let target: CBMutableCharacteristic = (dual && c.uuid == CHR2) ? ch2 : ch
        if dual && c.uuid != CHR2 { log("FFE0 不回包（模拟第一个候选服务是静默的）"); return }
        let code = b[2]
        if code == 0x0D {
            odo &+= 1
            if soc > 5 && odo % 10 == 0 { soc -= 1 }
            var f: [UInt8] = [0x07, 0x0C, 0x8D,
                              UInt8(odo >> 8), UInt8(odo & 0xFF), soc,
                              UInt8(range >> 8), UInt8(range & 0xFF),
                              UInt8(trip >> 8), UInt8(trip & 0xFF),
                              UInt8(speed >> 8), UInt8(speed & 0xFF)]
            f.append(f.reduce(0, ^))
            let d = Data(f)
            last = d
            log(String(format: "回车况 odo=%.1f soc=%d rng=%.1f trip=%.1f", Double(odo) / 10, soc, Double(range) / 10, Double(trip) / 10))
            if split { notify(d.prefix(7), to: target); notify(d.suffix(from: 7), to: target) } else { notify(d, to: target) }
        } else {
            let ack = Data([0x07, 0x01, code | 0x80, 0x00])
            last = ack
            log(String(format: "回执 指令 %02X", code))
            notify(ack, to: target)
        }
    }

    func notify(_ d: Data, to target: CBMutableCharacteristic) {
        queue.append((Data(d), target))
        flush()
    }

    func flush() {
        while let (d, target) = queue.first {
            if pm.updateValue(d, for: target, onSubscribedCentrals: nil) {
                log("已通知 \(hex(d))（特征 …\(target.uuid.uuidString.suffix(4))）")
                queue.removeFirst()
            } else { return }   // 发送队列满，等 isReady 回调
        }
    }

    func peripheralManagerIsReady(toUpdateSubscribers p: CBPeripheralManager) { flush() }
}

var name = "YD-SIM"
let args = CommandLine.arguments
if let i = args.firstIndex(of: "--name"), i + 1 < args.count { name = args[i + 1] }
let sim = Sim(name: name, split: args.contains("--split"), silent: args.contains("--silent"), dual: args.contains("--dual"))
signal(SIGTERM) { _ in log("退出"); exit(0) }
signal(SIGINT) { _ in log("退出"); exit(0) }
RunLoop.main.run()
