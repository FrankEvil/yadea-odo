#!/bin/bash
# 编译 Mac 端车机模拟器。命令行程序要嵌入带蓝牙用途说明的 Info.plist，否则访问蓝牙会被系统直接杀掉。
set -e
D="$(cd "$(dirname "$0")" && pwd)"
swiftc -O "$D/CarSim.swift" -o /tmp/yadea_carsim \
  -Xlinker -sectcreate -Xlinker __TEXT -Xlinker __info_plist -Xlinker "$D/Info.plist"
echo "已编译 /tmp/yadea_carsim"
