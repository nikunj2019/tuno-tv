#!/bin/bash
set -euo pipefail
mkdir -p assets evidence
echo '{"url":"http://127.0.0.1:18764/stalker_portal/c","mac":"00:00:00:00:00:01"}' > assets/portal.json
cp indi-release-unsigned.apk fixture.apk
zip -q fixture.apk assets/portal.json
keytool -genkeypair -alias fixture -keystore "$RUNNER_TEMP/fixture.p12" -storepass testing -keypass testing -dname "CN=Emulator" -keyalg RSA -validity 2
"$ANDROID_HOME/build-tools/35.0.0/apksigner" sign --ks "$RUNNER_TEMP/fixture.p12" --ks-pass pass:testing --out Indi-TV.apk fixture.apk
python3 tv-shell/android/indi/fixture.py &
server=$!
trap 'kill "$server"; adb logcat -d -s AndroidRuntime:E > evidence/errors.txt' EXIT
adb reverse tcp:18764 tcp:18764
adb install -r Indi-TV.apk
adb shell input keyevent 82
# Enter directional navigation mode on the generic Android system image before launching.
adb shell input keyevent DPAD_RIGHT
adb logcat -c
launch(){
  adb shell am force-stop tv.indi.player.preview
  adb shell am start -W -n tv.indi.player.preview/tv.indi.player.MainActivity
}
snapshot(){
  sleep 1
  adb exec-out screencap -p > "evidence/$1.png"
  adb shell rm -f /sdcard/state.xml
  adb shell uiautomator dump /sdcard/state.xml
  adb exec-out cat /sdcard/state.xml > "evidence/$1.xml"
  grep -q "$2" "evidence/$1.xml" || { cat "evidence/$1.xml"; exit 1; }
}
key(){
  for k in "$@"; do adb shell input keyevent "$k"; sleep .25; done
}
launch
snapshot 01-home "Sports Mix"
grep -q "Loading more" evidence/01-home.xml
if grep -q 'focused="true"' evidence/01-home.xml; then
  key DPAD_RIGHT DPAD_CENTER
else
  key DPAD_DOWN DPAD_DOWN DPAD_CENTER
fi
snapshot 02-picker "Choose 4 channels"
key DPAD_CENTER DPAD_DOWN DPAD_CENTER DPAD_DOWN DPAD_CENTER DPAD_DOWN DPAD_CENTER
snapshot 03-selected "4 / 4"
key BACK
key SEARCH
snapshot 04-search "Search everything"
adb shell input text India
snapshot 05-results "India News"
touch reject
launch
snapshot 06-denied "Retry"
grep -q 'declined this device' evidence/06-denied.xml
rm reject
key DPAD_CENTER
snapshot 07-retry "Sports Mix"
touch stall
launch
# The timer changes every second, so UIAutomator cannot wait for an idle screen here.
sleep 2
adb exec-out screencap -p > evidence/08-pending.png
key BACK
snapshot 09-cancel "Retry"
grep -q "Connection canceled" evidence/09-cancel.xml
rm stall
launch
snapshot 10-saved "Sports Mix"
touch slow
launch
sleep 31
snapshot 11-timeout "Timed out after 30 seconds"
rm slow
adb logcat -d -s AndroidRuntime:E > evidence/errors.txt
! grep -F "Process: tv.indi.player.preview," evidence/errors.txt
