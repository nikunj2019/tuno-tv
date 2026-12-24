#!/bin/bash
set -euo pipefail
mkdir -p evidence
adb install -r Indi-TV.apk
adb shell wm size 1080x1920
adb shell wm density 320
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
adb shell input keyevent 82
adb shell am start -W -n tv.indi.player.preview/tv.indi.player.MainActivity
trap 'adb logcat -d -s AndroidRuntime:E > evidence/errors.txt' EXIT
snapshot(){
  sleep 1
  adb exec-out screencap -p > "evidence/$1.png"
  adb shell uiautomator dump /sdcard/state.xml
  adb exec-out cat /sdcard/state.xml > "evidence/$1.xml"
  grep -q "$2" "evidence/$1.xml" || { cat "evidence/$1.xml"; exit 1; }
}
key(){
  for k in "$@"; do adb shell input keyevent "$k"; sleep .25; done
}
snapshot 01-setup "Try demo"
key DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_RIGHT DPAD_CENTER
sleep 1
snapshot 02-home "Sports Mix"
key DPAD_RIGHT DPAD_CENTER
snapshot 03-picker "Choose 4 channels"
key DPAD_CENTER DPAD_DOWN DPAD_CENTER DPAD_DOWN DPAD_CENTER DPAD_DOWN DPAD_CENTER
snapshot 04-selected "4 / 4"
key DPAD_CENTER
sleep 2
adb exec-out screencap -p > evidence/05-grid.png
key DPAD_RIGHT DPAD_DOWN DPAD_CENTER
adb exec-out screencap -p > evidence/06-full.png
key BACK BACK
snapshot 07-home "Sports Mix"
key DPAD_CENTER
sleep 2
adb exec-out screencap -p > evidence/08-video.png
key DPAD_CENTER
snapshot 09-list "Search everything"
key SEARCH
snapshot 10-search "Search everything"
adb shell input text India
snapshot 11-results "India Today"
adb logcat -d -s AndroidRuntime:E > evidence/errors.txt
! grep 'FATAL EXCEPTION' evidence/errors.txt
