#!/usr/bin/env python3
"""把 probe.js 注入模拟器上运行中的雅迪官方 App，收集结果并保存成 JSON。

用法：
    /tmp/yadea_frida_venv/bin/python tools/ble_probe/probe.py [输出文件] [等待秒数]

前提：
    1. 官方 App 已在模拟器上正常运行（必须先启动 App，再启动 frida-server，否则加固会拒绝加载）
    2. adb -s emulator-5554 forward tcp:27052 tcp:27042
"""
import json
import os
import sys
import threading

import frida

HOST = '127.0.0.1:27052'
TARGET = 'com.yadea.smartmoto'


def main():
    out_path = sys.argv[1] if len(sys.argv) > 1 else '/tmp/yadea_probe_out.json'
    wait = int(sys.argv[2]) if len(sys.argv) > 2 else 240

    device = frida.get_device_manager().add_remote_device(HOST)
    procs = [p for p in device.enumerate_processes() if p.name == TARGET]
    if not procs:
        sys.exit('官方 App 没在运行: ' + TARGET)
    session = device.attach(procs[0].pid)

    results = []
    done = threading.Event()

    def on_message(message, data):
        if message.get('type') == 'send':
            payload = message.get('payload')
            results.append(payload)
            kind = payload.get('kind') if isinstance(payload, dict) else '?'
            size = len(json.dumps(payload, ensure_ascii=False))
            print(f'[消息] {kind}  {size} 字节', flush=True)
            if kind in ('done', 'error') and kind == 'done':
                done.set()
            if kind == 'error':
                print('   ', json.dumps(payload, ensure_ascii=False)[:600], flush=True)
        else:
            print('[脚本错误]', message.get('description'), str(message.get('stack', ''))[:800], flush=True)
            done.set()

    def on_detached(reason, crash=None):
        print(f'[会话断开] {reason} {crash}', flush=True)
        done.set()

    session.on('detach', on_detached)
    script_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'probe.js')
    with open(script_path, encoding='utf-8') as f:
        script = session.create_script(f.read())
    script.on('message', on_message)
    script.load()
    done.wait(wait)
    with open(out_path, 'w', encoding='utf-8') as f:
        json.dump(results, f, ensure_ascii=False, indent=1)
    print('已保存', out_path, '共', len(results), '条消息', flush=True)


if __name__ == '__main__':
    main()
