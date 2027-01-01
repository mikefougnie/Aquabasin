#!/usr/bin/env bash
# 9:16 screenshots of the real app for the Play listing.
set -euo pipefail
pkg=com.mikefougnie.aquabasin
mkdir -p shots
adb shell wm size 1080x1920
adb shell wm density 420
adb shell settings put secure immersive_mode_confirmations confirmed
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n "$pkg/.MainActivity"
sleep 25
adb exec-out screencap -p > shots/1-menu.png

start() { # tap the menu button whose label starts with $1
  adb shell input swipe 540 1600 540 300 300
  sleep 3
  adb shell uiautomator dump /sdcard/u.xml
  b=$(adb shell cat /sdcard/u.xml | tr '>' '\n' | grep "text=\"$1" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
  read -r x1 y1 x2 y2 <<< "$(echo "$b" | grep -oE '[0-9]+' | tr '\n' ' ')"
  adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
  sleep 8
}
drop() { # aim at a point on the board, then hold there to drop
  adb shell input tap "$1" "$2"; sleep 1
  adb shell input swipe "$1" "$2" "$1" "$2" 1500; sleep 2
}

start "Free play"
adb exec-out screencap -p > shots/2-start.png
n=3
for p in "400 850" "680 850" "540 1000" "540 750" "540 900" "400 980" "680 980" "450 800" "630 800" "540 1050" "350 900" "730 900" "480 900" "600 950"; do
  drop $p
  case $n in 5|8|11|14) sleep 2; adb exec-out screencap -p > shots/$n-play.png ;; esac
  n=$((n + 1))
done
sleep 3
adb exec-out screencap -p > shots/99-built.png
