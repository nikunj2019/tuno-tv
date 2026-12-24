#!/bin/bash
set -euo pipefail
mkdir -p assets evidence
work=$(mktemp -d)
# Loopback-only mock, ephemeral signing key and fictional test identifier.
echo '{"url":"http://127.0.0.1:18764/stalker_portal/c","mac":"00:00:00:00:00:01"}' > assets/portal.json
cp indi-release-unsigned.apk fixture.apk
zip -q fixture.apk assets/portal.json
keytool -genkeypair -alias fixture -keystore "$work/fixture.p12" -storepass testing -keypass testing -dname "CN=Emulator" -keyalg RSA -validity 2
"$ANDROID_HOME/build-tools/35.0.0/apksigner" sign --ks "$work/fixture.p12" --ks-pass pass:testing --out Indi-TV.apk fixture.apk
fixture="$PWD/tv-shell/android/indi/fixture.py"
(cd "$work" && exec python3 "$fixture") &
server=$!
cleanup(){
  adb logcat -d -s AndroidRuntime:E > evidence/errors.txt || true
  adb shell wm size reset || true
  kill "$server" || true
  rm -rf "$work"
}
trap cleanup EXIT
adb reverse tcp:18764 tcp:18764
adb install -r Indi-TV.apk
adb shell input keyevent 82
adb logcat -c
launch(){
  adb shell am force-stop tv.indi.player.preview
  adb shell input keyevent DPAD_RIGHT
  adb shell am start -W -n tv.indi.player.preview/tv.indi.player.MainActivity
}
snapshot(){
  local name=$1 file="evidence/$1.xml"
  shift
  for attempt in 1 2 3; do
    sleep 0.7
    adb shell rm -f /sdcard/state.xml
    adb shell uiautomator dump /sdcard/state.xml || continue
    adb exec-out cat /sdcard/state.xml > "$file" || continue
    local ok=yes
    for expected in "$@"; do
      grep -Fiq -- "$expected" "$file" || ok=no
    done
    if [[ $ok == yes ]]; then
      adb exec-out screencap -p > "evidence/$name.png"
      return 0
    fi
  done
  adb exec-out screencap -p > "evidence/$name.png"
  echo "Expected on $name: $*"
  cat "$file"
  return 1
}
key(){
  for k in "$@"; do adb shell input keyevent "$k"; sleep .28; done
}
# Tap visible tab or category by label, accounting for icons, caps and padding.
tap(){
  local xy
  xy=$(python3 - "evidence/$1.xml" "$2" <<'PY'
import re,sys,xml.etree.ElementTree as ET
doc = ET.parse(sys.argv[1])
want = sys.argv[2].lower()
options = []
for node in doc.iter('node'):
    text = ' '.join((node.get('text') or node.get('content-desc', '')).lower().split())
    if want in text:
        x,y,r,b = map(int,re.findall(r'-?\d+',node.get('bounds')))
        # Categories live at the left. Tabs always live at the top, even if
        # Home also advertises the same action in a content card below.
        order = (x, y) if want in ("hindi news", "hindi movies") else (y, x)
        options.append((*order, text != want, (x+r)//2, (y+b)//2))
if not options:
    raise SystemExit('Missing label ' + want)
print(*min(options)[-2:])
PY
)
  read -r x y <<< "$xy"
  adb shell input tap "$x" "$y"
  sleep .45
}
size_check(){
  python3 - "evidence/$1.png" "evidence/$1.xml" "$2" "$3" <<'PY'
import re,struct,sys,xml.etree.ElementTree as ET
with open(sys.argv[1], 'rb') as f:
    dims = struct.unpack('>II', f.read(24)[16:24])
assert dims == tuple(map(int,sys.argv[3:])), dims
# This checks the result viewport itself. A footer at the bottom of a mostly
# unused screen must not pass the regression test.
bounds = [list(map(int,re.findall(r'-?\d+',node.get('bounds'))))
          for node in ET.parse(sys.argv[2]).iter('node')
          if node.get('scrollable') == 'true' or node.get('class','').endswith(('ListView','GridView','RecyclerView'))]
assert any(b[3] > .80*dims[1] and b[2] > .5*dims[0] for b in bounds), bounds
PY
}
touch "$work/hold-sync"
launch
snapshot 00-home "Live TV" "Movies" "Sports Mix"
tap 00-home "Live TV"
snapshot 01-live "Hindi News" "India News"
size_check 01-live 1920 1080
# Select a group whose channels are absent from the first global page.
tap 01-live "Hindi News"
snapshot 02-hindi "Savera Hindi" "Samay 24"
test -f "$work/live-filter-used"
rm "$work/hold-sync"
key DPAD_LEFT
snapshot 03-groups "Hindi News" "Gujarati"
key DPAD_RIGHT
snapshot 03a-remote "Savera Hindi" "Samay 24"
python3 - <<'FOCUS'
from xml.etree.ElementTree import parse
for name, target in [('03-groups','hindi news'),('03a-remote','savera hindi')]:
    selected=[n.get('text','').lower() for n in parse("evidence/"+name+".xml").iter("node") if n.get("selected")=="true"]
    assert target in selected,(name,selected)
FOCUS
key SEARCH
snapshot 04-search "Search everything"
size_check 04-search 1920 1080
adb shell input text India
snapshot 05-results "India News"
key BACK
# A new activity also checks that the account reconnects automatically.
launch
snapshot 06-home "Live TV" "Movies"
tap 06-home Movies
snapshot 07-movies "Hindi Movies" "Latest"
tap 07-movies "Hindi Movies"
snapshot 08-hindi-movies "Monsoon Road" "Amber Sky"
test -f "$work/movie-filter-used"
tap 08-hindi-movies "Monsoon Road"
snapshot 08a-detail "Watch now"
key BACK
snapshot 08a-return "Hindi Movies" "Amber Sky"
tap 08a-return "Series"
snapshot 08a-series "Hindi Series" "Nine Letters"
tap 08a-series "Guide"
snapshot 08a-guide "Hindi News" "India News"
tap 08a-guide "Settings"
snapshot 08a-settings "Video size"
# Four independent players on loopback. Keep the private account out of CI.
launch
snapshot 08b-home "Live TV" "Sports Mix"
tap 08b-home "Sports Mix"
snapshot 08c-picker "India News" "The Correspondent"
for station in "India News" "Morning Wire" "City Journal" "The Correspondent"; do
  tap 08c-picker "$station"
done
snapshot 08d-selected "4 / 4"
tap 08d-selected "4 / 4"
sleep 4
key DPAD_RIGHT
sleep .5
adb exec-out screencap -p > evidence/08e-quad.png
key DPAD_CENTER
sleep 1
adb exec-out screencap -p > evidence/08f-expanded.png
# Recreate at the taller aspect ratio reported on a folding screen.
adb shell am force-stop tv.indi.player.preview
adb shell wm size 1536x1384
sleep 1
launch
snapshot 09-tall-home "Live TV" "Movies"
tap 09-tall-home "Live TV"
snapshot 09-tall-live "Hindi News" "Gujarati"
size_check 09-tall-live 1536 1384
key SEARCH
snapshot 10-tall-search "Search everything"
size_check 10-tall-search 1536 1384
adb shell input text India
snapshot 11-tall-results "India News"
# Synthetic 16:9 broadcast test pattern served on loopback only, outside the APK.
launch
snapshot 11a-reopen "Watch live"
tap 11a-reopen "Watch live"
sleep 5
adb exec-out screencap -p > evidence/11b-fit.png
key DPAD_CENTER
snapshot 11c-preview "Live TV"
key BACK
sleep .4
adb shell input tap 1400 1320
sleep 4
adb exec-out screencap -p > evidence/11d-fill.png
adb shell am force-stop tv.indi.player.preview
adb shell wm size reset
sleep 1
touch "$work/reject"
launch
snapshot 12-denied "Retry" "declined this device"
rm "$work/reject"
key DPAD_CENTER
snapshot 13-retry "Live TV"
touch "$work/stall"
launch
# UIAutomator cannot wait for idle while the elapsed timer ticks.
sleep 2
adb exec-out screencap -p > evidence/14-pending.png
key BACK
snapshot 15-cancel "Retry" "Connection canceled"
rm "$work/stall"
launch
snapshot 16-saved "Live TV"
touch "$work/slow"
launch
sleep 31
snapshot 17-timeout "Timed out after 30 seconds"
rm "$work/slow"
adb logcat -d -s AndroidRuntime:E > evidence/errors.txt
! grep -F "Process: tv.indi.player.preview," evidence/errors.txt
