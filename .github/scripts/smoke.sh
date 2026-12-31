#!/usr/bin/env bash
# Install the app, open it, start Free play, and fail if it crashes.
set -euo pipefail
pkg=com.mikefougnie.aquabasin
mkdir -p smoke
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell settings put secure immersive_mode_confirmations confirmed
adb logcat -c
adb shell am start -W -n "$pkg/.MainActivity"
sleep 20
adb exec-out screencap -p > smoke/menu.png
# Controller keys do nothing on the menu, so tap "Free play" near the bottom of the card.
size=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
w=${size%x*}
h=${size#*x}
for y in 70 74 78 82; do adb shell input tap $((w / 2)) $((h * y / 100)); sleep 1; done
sleep 25
adb exec-out screencap -p > smoke/game.png
adb logcat -d > smoke/logcat.txt
if grep -E "FATAL EXCEPTION|Shader (compile|link) failed" smoke/logcat.txt; then
  grep -A30 "FATAL EXCEPTION" smoke/logcat.txt || true
  exit 1
fi
adb shell pidof "$pkg"
