#!/usr/bin/env bash
# Drives a debug build on an emulator through the whole dictation path: enable the accessibility
# service, open the keyboard, find the bubble, record, "transcribe" against a local stand-in for
# the speech API, and check that the text landed in the field.
# Usage: emulator-smoke.sh app-debug.apk [screenshot-dir]
set -euo pipefail

APK=$1
SHOTS=${2:-smoke-screens}
PKG=dev.legato.android
SERVICE=$PKG/$PKG.a11y.LegatoAccessibilityService
SENTENCE="Olá, este é um teste do emulador."
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$SHOTS"

shot() { adb exec-out screencap -p > "$SHOTS/$1.png"; echo "screenshot $1"; }

# Coordinates of the centre of the first node whose text or description contains $1.
# A dump suspends accessibility services for a moment, so wait for ours to come back.
find_node() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null
  adb exec-out cat /sdcard/ui.xml > "$SHOTS/ui.xml"
  sleep 3
  python3 - "$SHOTS/ui.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
needle = sys.argv[2].lower()
for node in ET.parse(sys.argv[1]).iter("node"):
    if needle in (node.get("text") or "").lower() or needle in (node.get("content-desc") or "").lower():
        l, t, r, b = map(int, re.findall(r"-?\d+", node.get("bounds")))
        print((l + r) // 2, (t + b) // 2)
        break
PY
}

tap_node() {
  local at
  at=$(find_node "$1")
  if [ -z "$at" ]; then
    echo "::error::No \"$1\" on screen"
    shot "missing-$2"
    grep -oE '(text|content-desc|package)="[^"]+"' "$SHOTS/ui.xml" | sort | uniq -c | head -60
    exit 1
  fi
  # shellcheck disable=SC2086
  adb shell input tap $at
}

# Centre of the overlay window the service draws, from the window manager's own list.
overlay_center() {
  adb shell dumpsys window windows | python3 -c '
import re, sys
text = sys.stdin.read()
for block in re.split(r"\n  Window #", text):
    if "Legato" in block.splitlines()[0] and "dev.legato.android/" not in block.splitlines()[0]:
        m = re.search(r"mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", block) or \
            re.search(r"frame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", block)
        if m:
            l, t, r, b = map(int, m.groups())
            print((l + r) // 2, (t + b) // 2, r - l, b - t)
            break
'
}

# Android drops a service that is enabled while its app counts as stopped, which on a slow
# emulator can still be the case a few seconds after launch. So ask until it is bound.
enable_service() {
  for _ in 1 2 3 4 5 6; do
    adb shell settings put secure enabled_accessibility_services $SERVICE
    adb shell settings put secure accessibility_enabled 1
    sleep 5
    if adb shell dumpsys accessibility | grep "Bound services" | grep -q Legato; then return 0; fi
  done
  echo "::error::The accessibility service could not be enabled"
  exit 1
}

python3 "$HERE/mock-speech-api.py" 8765 "$SENTENCE" > "$SHOTS/api.log" 2>&1 &
API=$!
trap 'kill $API 2>/dev/null || true' EXIT

# A fresh emulator is busy for a while; a launcher ANR dialog would sit over the app.
sleep 30
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null || true
adb install -r "$APK"
adb shell pm grant $PKG android.permission.RECORD_AUDIO
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true

# First launch as a new user sees it.
adb shell am start -W -n $PKG/.MainActivity
sleep 6
shot 01-first-run

# Then skip the checklist: the API engine pointed at the stand-in, reachable from the emulator
# as 10.0.2.2.
adb shell am force-stop $PKG
adb shell "run-as $PKG sh -c 'cat > files/settings.json'" <<JSON
{"engine":"api","apiBaseURL":"http://10.0.2.2:8765/v1","apiModel":"mock","language":"pt","onboarded":true,"autoUpdateCheck":false}
JSON
adb shell am start -W -n $PKG/.MainActivity
sleep 4
enable_service
shot 02-general
echo "enabled: $(adb shell settings get secure enabled_accessibility_services)"
adb shell dumpsys accessibility | grep -E "Bound services|Enabled services|Crashed services" | cut -c1-300

# The "Try it" field is near the top of General. Tapped by position: a UI dump would suspend the
# accessibility service just before the moment under test.
SIZE=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
adb shell input tap $((${SIZE%x*} / 2)) $((${SIZE#*x} * 41 / 100))
sleep 6
shot 04-keyboard-open

BUBBLE=$(overlay_center)
if [ -z "$BUBBLE" ]; then
  echo "::error::The bubble did not appear over the keyboard"
  adb shell dumpsys window windows | grep -E "Window #|mFrame=" | head -60
  adb shell dumpsys accessibility | grep -iE "legato|Bound services|Enabled services|Binding services|Crashed services|installed services" | cut -c1-300 | head -20
  adb logcat -d --pid "$(adb shell pidof $PKG)" | tail -150
  exit 1
fi
echo "bubble at $BUBBLE"
read -r BX BY _ _ <<< "$BUBBLE"

adb shell input tap "$BX" "$BY"
sleep 4
shot 05-recording
read -r PX PY _ _ <<< "$(overlay_center)"
adb shell input tap "${PX:-$BX}" "${PY:-$BY}"
sleep 6
shot 06-after

cat "$SHOTS/api.log"
adb logcat -d -s Legato:V | tail -20
adb logcat -d | grep -E "AndroidRuntime|FATAL EXCEPTION" -A 25 | head -80 || true
grep -q "wav=True" "$SHOTS/api.log" || { echo "::error::No recording reached the speech API"; adb logcat -d -t 300 | tail -120; exit 1; }
[ -n "$(find_node "teste do emulador")" ] || { echo "::error::The dictated text is not in the field"; adb logcat -d -t 300 | tail -120; exit 1; }
shot 07-typed

# A dictation the service hears nothing in: the "not caught" notice shows and then goes away,
# and the bubble is back for the next one.
adb shell am force-stop $PKG
adb shell "run-as $PKG sh -c 'cat > files/settings.json'" <<JSON
{"engine":"api","apiBaseURL":"http://10.0.2.2:8765/empty/v1","apiModel":"mock","language":"pt","onboarded":true,"autoUpdateCheck":false}
JSON
adb shell am start -W -n $PKG/.MainActivity
sleep 4
enable_service
adb shell input tap $((${SIZE%x*} / 2)) $((${SIZE#*x} * 41 / 100))
sleep 6
read -r BX BY _ _ <<< "$(overlay_center)"
adb shell input tap "$BX" "$BY"
sleep 3
read -r PX PY _ _ <<< "$(overlay_center)"
adb shell input tap "${PX:-$BX}" "${PY:-$BY}"
shot 09-not-caught
shot 10-not-caught-later
NOTICE=$(overlay_center)
echo "notice window: $NOTICE"
shot 10b-not-caught-later
# The notice is wider than the pill before it, and the window has to have grown with it.
read -r _ _ NW _ <<< "$NOTICE"
[ "${NW:-0}" -gt 300 ] || { echo "::error::The window did not grow for the notice"; exit 1; }
sleep 5
shot 11-after-notice
AFTER=$(overlay_center)
echo "after the notice: $AFTER"
read -r _ _ AW _ <<< "$AFTER"
[ -n "$AFTER" ] && [ "$AW" -lt 250 ] || { echo "::error::The notice did not give way to the bubble"; exit 1; }

# Close the keyboard, which covers the tab bar.
adb shell input keyevent KEYCODE_BACK
sleep 2
for tab in Vocabulary History About; do
  tap_node "$tab" "tab-$tab"
  sleep 2
  shot "08-$tab"
done
echo "Smoke test passed: the bubble recorded, the API was called and the text was typed."
