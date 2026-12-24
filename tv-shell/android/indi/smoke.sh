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
# Check decoded frames instead of counting player views or assuming that a
# create_link request means the player rendered. The emulator's raw RGBA
# screencap avoids any dependency on an image package in the CI runner.
wait_for_bars(){
  python3 - "$@" <<'PY'
import struct, subprocess, sys, time
cols = 1 if sys.argv[1:] == ["expanded"] else 2
expected = [1] if cols == 1 else list(map(int, sys.argv[1:]))
deadline = time.monotonic() + 15
while True:
    shot = subprocess.check_output(["adb", "exec-out", "screencap"])
    w, h, fmt = struct.unpack_from("<III", shot)
    start = len(shot) - 4*w*h
    assert fmt in (1, 2) and start in (12, 16), (w, h, fmt, start)
    visible = []
    for index in range(cols*cols):
        row, col = divmod(index, cols)
        # Sample inside the yellow, cyan and magenta bars, away from badges.
        for x, rgb in [(0.215, (1,1,0)), (0.358, (0,1,1)), (0.64, (1,0,1))]:
            offset = start + 4*(int((row+.35)*h/cols)*w + int((col+x)*w/cols))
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
touch "$work/hold-sync"
launch
snapshot 00-home "India News" "Live now" "Live TV" "Movies" "Sports Mix"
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
snapshot 06-home "Live TV" "Movies" "India News" "Live now"
# Test the first home card without touch input, then verify the same card has
# focus on return. Check the focused subtree, not the tab label.
snapshot 06a-home-card "Live now"
key DPAD_CENTER
wait_for_bars expanded
adb exec-out screencap -p > evidence/06b-live-playing.png
adb shell input keyevent --longpress DPAD_LEFT
snapshot 06b-live-paused "Paused" "Seek unavailable" "India News"
key DPAD_LEFT
snapshot 06b-live-safe "Paused" "Seek unavailable" "India News"
key DPAD_CENTER
key BACK
snapshot 06c-home-return "Live TV" "Movies" "Recently watched"
python3 - <<'PY'
import xml.etree.ElementTree as ET
def focus_title(name):
    root=ET.parse("evidence/"+name+".xml")
    node=next(n for n in root.iter("node") if n.get("focused")=="true")
    assert node.get("clickable")=="true", node.attrib
    return " ".join(n.get("text","")+" "+n.get("content-desc","") for n in node.iter("node")).casefold()
before=focus_title("06a-home-card")
after=focus_title("06c-home-return")
# The fixture puts English News first. A remote returning to the navigation is a
# regression even when the correct title is still visible lower down.
assert "india news" in before and "india news" in after, (before,after)
PY
tap 06c-home-return Movies
snapshot 07-movies "Hindi Movies" "Latest"
tap 07-movies "Hindi Movies"
snapshot 08-hindi-movies "Monsoon Road" "Amber Sky"
test -f "$work/movie-filter-used"
tap 08-hindi-movies "Monsoon Road"
snapshot 08a-detail "Watch now"
tap 08a-detail "Watch now"
wait_for_bars expanded
sleep 1.3
key 127 # MEDIA_PAUSE
snapshot 08a-vod-paused "Paused" "Seek" "00:35"
grep -qx 'vod create_link 7100' "$work/mix.log"
grep -qx 'vod GET 7100' "$work/mix.log"
key DPAD_RIGHT
snapshot 08a-vod-forward "Paused" "Seek" "00:35"
key DPAD_LEFT
snapshot 08a-vod-backward "Paused" "Seek" "00:35"
key DPAD_CENTER # Resume using OK
sleep 2
key DPAD_CENTER # Pause using OK
snapshot 08a-vod-resumed "Paused" "Seek" "00:35"
key MEDIA_FAST_FORWARD
snapshot 08a-vod-media-forward "Paused" "Seek" "00:35"
key MEDIA_REWIND
snapshot 08a-vod-media-rewind "Paused" "Seek" "00:35"
# Tap the middle of the 35-second timeline, then switch immediately back to
# the remote. A first press swallowed by touch-mode exit fails this check.
adb shell input tap 960 912
snapshot 08a-vod-midpoint "Paused" "Seek" "00:35"
key DPAD_LEFT
snapshot 08a-vod-touch-remote "Paused" "Seek" "00:35"
# Elapsed must reflect a real seek in both directions. The paused timeline
# stays still while the accessibility dump waits for UI idle.
python3 - <<'PY'
import re,xml.etree.ElementTree as ET
def elapsed(stage):
    root=ET.parse("evidence/08a-vod-"+stage+".xml")
    labels=[n.get("text","").strip() for n in root.iter("node")]
    assert any(n.get("class","").endswith("SeekBar") or
               n.get("content-desc","").casefold().startswith("seek")
               for n in root.iter("node")), (stage,labels)
    times=[int(t.split(":")[1]) for t in labels if re.fullmatch(r"00:\d\d",t)]
    assert 35 in times, (stage,labels)
    times.remove(35)
    assert len(times)==1, (stage,times)
    return times[0]
start,ahead,back,resumed=[elapsed(s) for s in ("paused","forward","backward","resumed")]
print("VOD elapsed seconds",start,ahead,back,resumed,"duration 35")
assert 0 < start < 23
assert abs(ahead-start-10)<=1 and abs(ahead-back-10)<=1
assert abs(start-back)<=1 and resumed>back
assert abs(elapsed("media-forward")-resumed-10)<=1
assert abs(elapsed("media-rewind")-resumed)<=1
mid=elapsed("midpoint")
assert 16<=mid<=19,mid
assert abs(elapsed("touch-remote")-mid+10)<=1
PY
key BACK
snapshot 08a-return "Hindi Movies" "Amber Sky"
tap 08a-return "Series"
snapshot 08a-series "Hindi Series" "Nine Letters"
tap 08a-series "Guide"
snapshot 08a-guide "Hindi News" "India News"
tap 08a-guide "Settings"
snapshot 08a-settings "Video size"
# Select four independent stations from the same provider.
start_mix(){
  local home=$1 picker=$2 selected=$3 station
  launch
  snapshot "$home" "Live TV" "Sports Mix"
  tap "$home" "Sports Mix"
  snapshot "$picker" "India News" "The Correspondent" "4 up"
  for station in "India News" "Morning Wire" "City Journal" "The Correspondent"; do
    tap "$picker" "$station"
  done
  snapshot "$selected" "4 / 4" "4 up"
  tap "$selected" "4 / 4"
}
# Each fixture is a tiny fast-start MP4, served in a single GET. Check for
# duplicate or missing links and requests, independent of player start order.
check_mix_requests(){
  local id
  diff -u <(
    for id in 1300 1301 1302 1303; do
      printf 'four-up create_link %s\nfour-up HTTP200 %s\n' "$id" "$id"
    done | sort
  ) <(grep "^four-up " "$work/mix.log" | sort)
}
# Four independent players on loopback. Keep the private account out of CI.
touch "$work/four-up"
start_mix 08b-home 08c-picker 08d-selected
wait_for_bars 1 2 3 4
key DPAD_RIGHT
sleep .5
adb exec-out screencap -p > evidence/08e-quad.png
key DPAD_CENTER
wait_for_bars expanded
check_mix_requests
adb exec-out screencap -p > evidence/08f-expanded.png
# Back must reveal all four feeds without re-resolving or reopening any stream.
key BACK
wait_for_bars 1 2 3 4
adb exec-out screencap -p > evidence/08f-restored.png
adb shell am force-stop tv.indi.player.preview
check_mix_requests
rm "$work/four-up"
# Recreate at the taller aspect ratio reported on a folding screen.
adb shell am force-stop tv.indi.player.preview
adb shell wm size 1536x1384
sleep 1
launch
snapshot 09-tall-home "Live TV" "Movies" "India News" "Gujarati" "Recently watched"
tap 09-tall-home "Live TV"
snapshot 09-tall-live "Hindi News" "Gujarati"
size_check 09-tall-live 1536 1384
key SEARCH
snapshot 10-tall-search "Search everything"
size_check 10-tall-search 1536 1384
adb shell input text India
snapshot 11-tall-results "India News"
# On a 1536x1384 viewport the centered 16:9 frame has margins of 260 px
# above and below. Verify by sampling the green center bar before and after Fill.
check_framing(){
  python3 - "$1" <<'PY'
import struct,subprocess,sys
shot=subprocess.check_output(["adb","exec-out","screencap"])
w,h,fmt=struct.unpack_from("<III",shot)
start=len(shot)-w*h*4
assert (w,h)==(1536,1384) and fmt in (1,2) and start in (12,16)
def green(y):
    ix=start+4*(y*w+w//2)
    r,g,b=shot[ix:ix+3]
    return g>100 and r<80 and b<80
assert green(h//2), "No video rendered"
# The test pattern has other colors below its large upper bars. Check the
# upper edge and black borders independently instead of assuming symmetry.
if sys.argv[1]=="fit":
    assert not green(165) and green(310), "Expected the picture centered inside the viewport"
    for y in (180,h-180):
        ix=start+4*(w*y+w//2)
        assert max(shot[ix:ix+3])<40, "Fit margins should be black"
else:
    assert green(165), "Expected the picture to fill the viewport"
PY
}
# Synthetic 16:9 broadcast test pattern served on loopback only, outside the APK.
launch
snapshot 11a-reopen "India News"
tap 11a-reopen "India News"
sleep 5
adb exec-out screencap -p > evidence/11b-fit.png
check_framing fit
key DPAD_CENTER
snapshot 11c-preview "Live TV"
key BACK
sleep 4
adb shell input tap 768 692
sleep .2
adb shell input tap 1400 1320
sleep 4
adb exec-out screencap -p > evidence/11d-fill.png
check_framing fill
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
snapshot 16-saved "Live TV" "Movies" "Series" "Settings"
# Personalize one specific provider group, reconnect and undo the change.
# The fixture intentionally includes GUJARATI 24X7, GUJARATI MOVIES and
# GUJARATI SERIES. Match the Live group title exactly, never a substring.
tap 16-saved "Settings"
snapshot 16a-settings "Customize Home"
tap 16a-settings "Customize Home"
snapshot 16b-custom "Languages" "Manage groups" "Home rows" "Startup screen" "Card size" "Family filter"
tap 16b-custom "Manage groups"
snapshot 16c-groups 'text="GUJARATI"' "Shown" "Pin"
tap 16c-groups "Gujarati"
tap 16c-groups "Done"
sleep 1
launch
snapshot 16d-personalized "Live TV" "Settings"
tap 16d-personalized "Live TV"
snapshot 16e-hidden "Hindi News" "English News"
if grep -Fiq 'text="GUJARATI"' evidence/16e-hidden.xml; then
  echo "Hidden Gujarati group remained in the Live TV list"
  exit 1
fi
# The settings entry and menu buttons stay fixed at this viewport. Reuse
# their measured bounds. Read the new group state before restoring it.
tap 16e-hidden "Settings"
tap 16a-settings "Customize Home"
tap 16b-custom "Manage groups"
snapshot 16f-reopen 'text="GUJARATI"' 'text="Hidden"'
tap 16f-reopen "Gujarati"
tap 16f-reopen "Done"
snapshot 16g-reloaded "Live TV" "Settings"
tap 16g-reloaded "Live TV"
snapshot 16h-restored "Hindi News" 'text="GUJARATI"' "English News"

touch "$work/slow"
launch
sleep 31
snapshot 17-timeout "Timed out after 30 seconds"
rm "$work/slow"
# A single provider category should open a packed, paginated Home grid.
# Check actual poster bounds, not a fullscreen container or sticky footer.
kids_grid(){
  local name=$1 width=$2 height=$3 rows=$4 wait_for=$5
  launch
  snapshot "$name-home" 'text="KIDS MOVIES"'
  tap "$name-home" "KIDS MOVIES"
  # The first page has only eight titles. Wait for later pages to arrive.
  snapshot "$name-grid" "Silver Kite" "$wait_for" "android.widget.GridView"
  key DPAD_DOWN DPAD_DOWN
  snapshot "$name-down" "android.widget.GridView" "$wait_for"
  python3 - "$name" "$width" "$height" "$rows" <<'PY'
import re,struct,sys,xml.etree.ElementTree as ET
prefix="evidence/"+sys.argv[1]
w,h,minimum=map(int,sys.argv[2:])
with open(prefix+"-grid.png","rb") as f:
    assert struct.unpack(">II",f.read(24)[16:24])==(w,h)
def check(stage):
    root=ET.parse(prefix+"-"+stage+".xml")
    grid=next(n for n in root.iter("node") if n.get("class")=="android.widget.GridView")
    # The filter chip may remain. A second button for the same, sole
    # category is redundant and displaces a full row of posters.
    labels=[n for n in root.iter("node") if n.get("clickable")=="true" and
            any(t.get("text","").strip().upper()=="KIDS MOVIES" for t in n.iter("node"))]
    assert len(labels)<=1, (stage,"Duplicate category tile",len(labels))
    posters={}
    selected=[]
    for tile in grid:
        for node in tile.iter("node"):
            desc=" ".join(node.get("content-desc","").split())
            if not desc.upper().endswith(" KIDS MOVIES"):
                continue
            assert desc not in posters, (stage,"Repeated movie",desc)
            posters[desc]=list(map(int,re.findall(r"-?\d+",node.get("bounds"))))
            if any(t.get("selected")=="true" for t in tile.iter("node")):
                selected.append(desc)
    assert posters, (stage,"Missing movie artwork tiles")
    # Ignore clipped bottom rows and tolerate a small focus enlargement.
    tallest=max(b-t for l,t,r,b in posters.values())
    rows=[]
    for name,(l,t,r,b) in sorted(posters.items(),key=lambda p:p[1][1]):
        if b-t<.90*tallest: continue
        if not rows or t-rows[-1][0]>.25*tallest: rows.append((t,[]))
        rows[-1][1].append(name)
    assert len(rows)>=minimum and all(len(row)>=4 for _,row in rows[:minimum]), (stage,rows)
    assert max(b for l,t,r,b in posters.values())>=.75*h, (stage,posters)
    if stage=="down":
        assert grid.get("focused")=="true" and len(selected)==1 and selected[0] in rows[1][1], (stage,selected,rows)
    print(prefix,stage,"full rows",len(rows),"visible titles",len(posters),"selected",selected)
check("grid")
check("down")
PY
}
touch "$work/kids-grid"
kids_grid 18-tv 1920 1080 2 "Silver Island"
adb shell am force-stop tv.indi.player.preview
adb shell wm size 1536x1384
sleep 1
kids_grid 19-tall 1536 1384 4 "Silver Castle"
rm "$work/kids-grid"
adb logcat -d -s AndroidRuntime:E > evidence/errors.txt
! grep -F "Process: tv.indi.player.preview," evidence/errors.txt
