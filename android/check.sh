#!/usr/bin/env bash
set -euo pipefail
mkdir -p device-check
adb install android/app/build/outputs/apk/debug/app-debug.apk
adb install android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell locksettings set-disabled false
adb shell settings put secure lock_screen_lock_after_timeout 0
for width in 360 412; do
    adb shell wm density 320
    adb shell wm size "$((width * 2))x1600"
    sleep 1
    adb shell am instrument -w app.vynl.test/app.vynl.Smoke | tee "device-check/$width.txt"
    adb logcat -d -s AndroidRuntime:E Vynl:E > "device-check/$width.log"
    for name in home search library player; do
        adb exec-out run-as app.vynl cat "cache/$name.png" > "device-check/$width-$name.png" || true
    done
    grep -F 'checks=passed' "device-check/$width.txt"
done
