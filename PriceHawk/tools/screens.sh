#!/usr/bin/env bash
# Drives the app on an emulator with real searches and saves screenshots to shots/.
# Used by CI to review the UI; not part of the app.
set -u
PKG=com.rinkstream.pricehawk
mkdir -p shots
shot() { sleep 1; adb exec-out screencap -p > "shots/$1.png"; echo "shot $1"; }
dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml; }
# Tap the first on-screen element whose text or description contains $1.
tap() {
  local b
  b=$(dump | python3 -c "
import sys,re
s=sys.stdin.read(); key=sys.argv[1]
for m in re.finditer(r'<node [^>]*>', s):
    n=m.group(0)
    t=re.search(r' text=\"([^\"]*)\"', n); d=re.search(r'content-desc=\"([^\"]*)\"', n)
    if (t and key in t.group(1)) or (d and key in d.group(1)):
        x1,y1,x2,y2=map(int,re.search(r'bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',n).groups())
        print((x1+x2)//2,(y1+y2)//2); break
" "$1")
  if [ -n "$b" ]; then adb shell input tap $b; echo "tapped '$1' at $b"; else echo "NOT FOUND: $1"; fi
}
type_text() { adb shell input text "$(echo "$1" | sed 's/ /%s/g')"; }
scroll() { adb shell input swipe 540 1900 540 700 400; sleep 1; }

adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb install -r PriceHawk.apk
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb shell am start -n $PKG/.MainActivity; sleep 8
shot 01-empty

# Item 1 via the add screen.
tap "Watch an item"; sleep 2
type_text "Ninja ES601"; sleep 12; shot 02a-add-suggestions
type_text "C"; adb shell input keyevent 66
sleep 50; shot 02-add-results
scroll; shot 03-add-target
tap "Watch Ninja"; sleep 45
shot 04-item
tap "Check now"; sleep 45
shot 05-item-checked
scroll; shot 06-item-chart
scroll; shot 07-item-offers
tap "Best Buy"; sleep 2; shot 08-item-receipt
scroll; shot 09-item-more
adb shell input keyevent 4; sleep 2

# Item 2.
tap "Watch an item"; sleep 2
type_text "Intel Core i5-14600K"; adb shell input keyevent 66
sleep 50; tap "Watch Intel"; sleep 45
adb shell input keyevent 4; sleep 2
shot 10-home

adb shell cmd uimode night yes; sleep 4
shot 11-home-dark
tap "Ninja ES601C"; sleep 3; shot 12-item-dark
scroll; shot 13-item-dark-chart
adb shell input keyevent 4; sleep 2
adb shell cmd uimode night no; sleep 3

tap "Settings"; sleep 2; shot 14-settings
tap "Stores"; sleep 2; shot 15-sources
tap "Test all stores"; sleep 50; shot 16-sources-test
scroll; shot 17-sources-test2
echo done
