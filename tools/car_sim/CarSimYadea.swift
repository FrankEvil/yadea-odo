// 冒充真车的 BLE 外设（macOS CBPeripheralManager）
// 目的：让官方 App 以为连上了自己的车，从而观察它写什么、并用真车帧当输入看它解析出什么。
//
// 编译：swiftc -O -o /tmp/yadea_carsim_yadea tools/car_sim/CarSimYadea.swift
// 运行：/tmp/yadea_carsim_yadea [--name <广播名>]

import Foundation
import CoreBluetooth

// 真车服务（来自真车实测）
let SVC_A = CBUUID(string: "E7810B92-73AE-499D-8C15-FAA9AEF0C3F2")
let CHR_A_W = CBUUID(string: "BEF8E7E0-9C21-4C9E-B632-BD58C1009F9F")   // 写+读
let CHR_A_N = CBUUID(string: "BEF8E7E1-9C21-4C9E-B632-BD58C1009F9F")   // 通知
let SVC_B = CBUUID(string: "E7810BD2-73AE-499D-8C15-FAA9AEF0C3F2")
let CHR_B_W = CBUUID(string: "BEF8E821-9C21-4C9E-B632-BD58C1009F9F")   // 写
let CHR_B_N = CBUUID(string: "BEF8E820-9C21-4C9E-B632-BD58C1009F9F")   // 通知

func hex(_ d: Data) -> String { d.map { String(format: "%02X", $0) }.joined(separator: " ") }
let fmt: DateFormatter = { let f = DateFormatter(); f.dateFormat = "HH:mm:ss.SSS"; return f }()
func log(_ s: String) { print("\(fmt.string(from: Date())) \(s)"); fflush(stdout) }

// 真车回包（177 字节，取自 docs/analysis/frames/yd_185540.txt）
let FRAME_HEX = """
59 44 2A AA 1A 02 09 01 C3 49 FC FF FF FF FF FF FF FF FF FF FF FD D2 FF FF FF FD FF E3 FD FF 29
FF FF FF FF B6 FD E8 E7 FF FF FF FF FF FF 3F FF 3F FB FD CF FD FF FF FF FF FF FF FF FF FF FF FF
FF FF EE 6F 00 00 00 00 00 00 FC 82 FC FF FF FF FF FF FF FF A4 FF FF FF FF FF FF FF FF FF FF FF
FF FF FF FF FF FF 5F F3 FF FF FF FF FF FF FF FF FF FF FF FF FF FF FF FF FF FF FF FF FF 3F 76 00
3C FF FF FF FF FF FF FF 7F FF FF 33 38 38 30 33 FF FF FF FF FF 6B 05 FF FF FF FF FF FF FF FF FF
FF FF F9 C3 F1 FF 85 4B 4A
"""

func parseHex(_ s: String) -> Data {
    let parts = s.split(whereSeparator: { $0 == " " || $0 == "\n" || $0 == "\t" })
    var bytes = [UInt8]()
    for p in parts {
        if let v = UInt8(p, radix: 16) { bytes.append(v) }
    }
    return Data(bytes)
}

final class Sim: NSObject, CBPeripheralManagerDelegate {
    var pm: CBPeripheralManager!
    var chAN: CBMutableCharacteristic!
    var chBN: CBMutableCharacteristic!
    var chAW: CBMutableCharacteristic!
    var chBW: CBMutableCharacteristic!
    let advName: String
    let frame: Data

    init(name: String) {
        self.advName = name
        self.frame = parseHex(FRAME_HEX)
        super.init()
        pm = CBPeripheralManager(delegate: self, queue: nil)
        log("准备广播名=\(name)  帧长=\(frame.count)")
    }

    func peripheralManagerDidUpdateState(_ p: CBPeripheralManager) {
        log("状态 \(p.state.rawValue)")
        guard p.state == .poweredOn else { return }

        chAW = CBMutableCharacteristic(type: CHR_A_W, properties: [.write, .writeWithoutResponse, .read],
                                       value: nil, permissions: [.writeable, .readable])
        chAN = CBMutableCharacteristic(type: CHR_A_N, properties: [.notify],
                                       value: nil, permissions: [])
        chBW = CBMutableCharacteristic(type: CHR_B_W, properties: [.write, .writeWithoutResponse],
                                       value: nil, permissions: [.writeable])
        chBN = CBMutableCharacteristic(type: CHR_B_N, properties: [.notify],
                                       value: nil, permissions: [])

        let sa = CBMutableService(type: SVC_A, primary: true)
        sa.characteristics = [chAW, chAN]
        let sb = CBMutableService(type: SVC_B, primary: true)
        sb.characteristics = [chBW, chBN]

        p.add(sa); p.add(sb)
        log("服务已添加 A=\(SVC_A) B=\(SVC_B)")
    }

    func peripheralManager(_ p: CBPeripheralManager, didAdd s: CBService, error: Error?) {
        if let e = error { log("加服务失败 \(e)"); return }
        log("服务就绪 \(s.uuid)")
        if p.isAdvertising { return }
        p.startAdvertising([
            CBAdvertisementDataLocalNameKey: advName,
            CBAdvertisementDataServiceUUIDsKey: [SVC_A, SVC_B]
        ])
    }

    func peripheralManagerDidStartAdvertising(_ p: CBPeripheralManager, error: Error?) {
        if let e = error { log("广播失败 \(e)") } else { log("广播中：\(advName)") }
    }

    func peripheralManager(_ p: CBPeripheralManager, central: CBCentral, didSubscribeTo c: CBCharacteristic) {
        log("被订阅 \(c.uuid)  central=\(central.identifier)")
    }
    func peripheralManager(_ p: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom c: CBCharacteristic) {
        log("取消订阅 \(c.uuid)")
    }
    func peripheralManager(_ p: CBPeripheralManager, didReceiveRead r: CBATTRequest) {
        log("读 \(r.characteristic.uuid) offset=\(r.offset)")
        r.value = Data([0x00])
        p.respond(to: r, withResult: .success)
    }

    func peripheralManager(_ p: CBPeripheralManager, didReceiveWrite reqs: [CBATTRequest]) {
        for r in reqs {
            let d = r.value ?? Data()
            log("写入 \(d.count)B -> \(r.characteristic.uuid)  :  \(hex(d))")
        }
        if let first = reqs.first { p.respond(to: first, withResult: .success) }
        // 收到任何写入，1 秒后把真车帧推到两个通知特征
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.8) { [weak self] in
            self?.pushFrame()
        }
    }

    func pushFrame() {
        guard let p = pm, let f = Optional(frame) else { return }
        if let an = chAN {
            let ok = p.updateValue(f, for: an, onSubscribedCentrals: nil)
            log("推送 A 通知 \(f.count)B ok=\(ok)")
        }
        if let bn = chBN {
            let ok = p.updateValue(f, for: bn, onSubscribedCentrals: nil)
            log("推送 B 通知 \(f.count)B ok=\(ok)")
        }
    }
}

var name = "YD00112233"
var args = CommandLine.arguments
for i in 1..<args.count {
    if args[i] == "--name", i + 1 < args.count { name = args[i + 1] }
}
let sim = Sim(name: name)
RunLoop.main.run()
