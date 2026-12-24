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
  if [[ -f "$work/mix.log" ]]; then cp "$work/mix.log" evidence/mix.log; fi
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
# Use the same station order for every test. Only the fixture profile changes.
start_mix(){
  local home=$1 picker=$2 selected=$3 mode=$4 station
  launch
  snapshot "$home" "Live TV" "Sports Mix"
  tap "$home" "Sports Mix"
  snapshot "$picker" "India News" "The Correspondent" "$mode"
  for station in "India News" "Morning Wire" "City Journal" "The Correspondent"; do
    tap "$picker" "$station"
  done
  snapshot "$selected" "4 / 4" "$mode"
  tap "$selected" "4 / 4"
}
# Check decoded frames instead of counting player views or assuming that a
# create_link request means the player rendered. The emulator's raw RGBA
# screencap avoids any dependency on an image package in the CI runner.
wait_for_bars(){
  python3 - "$@" <<'PY'
import struct, subprocess, sys, time
expected = list(map(int, sys.argv[1:]))
deadline = time.monotonic() + 15
while True:
    shot = subprocess.check_output(["adb", "exec-out", "screencap"])
    w, h, fmt = struct.unpack_from("<III", shot)
    start = len(shot) - 4*w*h
    assert fmt in (1, 2) and start in (12, 16), (w, h, fmt, start)
    visible = []
    for index in range(4):
        row, col = divmod(index, 2)
        # Sample inside the yellow, cyan and magenta bars, away from badges.
        for x, rgb in [(0.215, (1,1,0)), (0.358, (0,1,1)), (0.64, (1,0,1))]:
            offset = start + 4*(int((row+.35)*h/2)*w + int((col+x)*w/2))
            if tuple(int(c > 100) for c in shot[offset:offset+3]) != rgb:
                break
        else:
            visible.append(index + 1)
    if visible == expected:
        break
    if time.monotonic() > deadline:
        raise SystemExit(f"Test bars visible on {visible}, expected {expected}")
    time.sleep(.4)
PY
}
# Four independent players on loopback. Keep the private account out of CI.
start_mix 08b-home 08c-picker 08d-selected "Multi-live"
sleep 4
key DPAD_RIGHT
sleep .5
adb exec-out screencap -p > evidence/08e-quad.png
key DPAD_CENTER
sleep 1
adb exec-out screencap -p > evidence/08f-expanded.png
# A single-connection account must not open extra feeds when focus moves.
adb shell am force-stop tv.indi.player.preview
touch "$work/one-stream"
start_mix 08g-home 08g-picker 08g-selected "One stream"
wait_for_bars 1
key DPAD_RIGHT
sleep 2
wait_for_bars 1
adb exec-out screencap -p > evidence/08h-one-stream.png
diff -u <(echo 'one-stream create_link 1300') "$work/mix.log"
key DPAD_CENTER
wait_for_bars 2
sleep 2
wait_for_bars 2
adb exec-out screencap -p > evidence/08i-switched.png
adb shell am force-stop tv.indi.player.preview
diff -u <(printf 'one-stream create_link %s\n' 1300 1301) "$work/mix.log"
rm "$work/one-stream"
# Missing provider fields must show unknown, with the cautious default.
touch "$work/no-limit-field"
launch
snapshot 08i-unknown-home "Live TV" "Sports Mix"
tap 08i-unknown-home "Sports Mix"
snapshot 08i-unknown-picker "Limit unknown" "One stream"
adb shell am force-stop tv.indi.player.preview
rm "$work/no-limit-field"
# A rejected fourth media GET must leave the other players intact. Observe
# beyond both reconnect delays to catch an unwanted automatic retry.
touch "$work/denied-feed"
start_mix 08j-home 08j-picker 08j-selected "Multi-live"
snapshot 08k-denied-feed "HTTP 403"
sleep 5
wait_for_bars 1 2 3
snapshot 08l-stable-grid "HTTP 403"
python3 - <<'PY'
import re, xml.etree.ElementTree as ET
nodes = ET.parse("evidence/08l-stable-grid.xml").iter("node")
errors = [list(map(int, re.findall(r'\d+', n.get('bounds'))))
          for n in nodes if 'HTTP 403' in n.get('text', '')]
assert len(errors) == 1 and errors[0][0] >= 960 and errors[0][1] >= 540, errors
PY
key MEDIA_PLAY_PAUSE
wait_for_bars 1
adb exec-out screencap -p > evidence/08m-reduced.png
adb shell am force-stop tv.indi.player.preview
test "$(grep -c '^denied-feed HTTP403 1303$' "$work/mix.log")" -eq 1
rm "$work/denied-feed"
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
