#!/usr/bin/env bash
set -euo pipefail
mkdir -p install-check
adb shell getprop ro.product.cpu.abilist | tee install-check/abis.txt
grep -q 'armeabi-v7a' install-check/abis.txt
adb shell wm size 720x1600
adb shell wm density 320
for apk in universal arm32; do
    adb logcat -c
    adb install -r "packages/vynl-$apk.apk"
    adb shell dumpsys package app.vynl | grep 'primaryCpuAbi=armeabi-v7a'
    adb shell am start -W -S -n app.vynl/.MainActivity
    sleep 8
    adb shell screencap -p "/sdcard/$apk.png"
    adb pull "/sdcard/$apk.png" "install-check/$apk.png"
    adb logcat -d -s AndroidRuntime:E > "install-check/$apk.log"
    adb shell pidof app.vynl
    adb shell uiautomator dump /sdcard/vynl.xml
    adb shell cat /sdcard/vynl.xml > "install-check/$apk.xml"
    grep -q 'package="app.vynl"' "install-check/$apk.xml"
    grep -q 'text="Vynl"' "install-check/$apk.xml"
done
