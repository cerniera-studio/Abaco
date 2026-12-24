#!/usr/bin/env bash
# Back closes what is open, not Abaco (24 Dec 2026). An app built for Android 16 is never sent
# onBackPressed there, so Back in Settings or the unit picker closed the whole app (Cielo had the same
# fault on 22 Dec). Settings and the unit picker, on the cover and the main screen: Back closes the
# sheet with Abaco still up; Back again leaves Abaco. Debug build (its --es open hooks), Android 16.
set +e
PKG=com.cerniera.abaco; FAIL=0
out=back.txt; : > $out
note() { echo "::notice::back $*" | tee -a $out; }
fail() { echo "::error::back $*" | tee -a $out; FAIL=1; }
adb install -r "${1:-$(find a16-apk -name '*.apk' | head -1)}" >/dev/null
adb shell settings put global hide_error_dialogs 1
V="Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
up() { adb shell dumpsys activity activities </dev/null | grep -E "topResumedActivity|ResumedActivity:" | grep -q "$PKG"; }
look() { for t in 1 2 3 4 5 6; do adb shell rm -f /sdcard/ui.xml </dev/null; timeout 30 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 </dev/null
  x=$(adb shell cat /sdcard/ui.xml 2>/dev/null </dev/null); [ -n "$x" ] && { echo "$x"; return; }; sleep 1; done; }
shown() { look | grep -qF "$1"; }
opened() { for t in 1 2 3 4 5; do shown "$1" && return 0; sleep 2; done; return 1; }
back() { adb shell input keyevent KEYCODE_BACK </dev/null; sleep 2; }
open() { adb shell am force-stop $PKG </dev/null; adb shell am start -W -n $PKG/.MainActivity --es open $1 >/dev/null </dev/null; sleep 6; }
for screen in "cover 823x1920 320" "main 1503x1568 280"; do
  set -- $screen; adb shell wm density $3; adb shell wm size $2; sleep 3
  for s in "settings|exact decimals" "units|Convert from"; do
    name=${s%%|*}; word=${s##*|}; open $name
    opened "$word" || { adb exec-out screencap -p > back-$1-$name.png; fail "$V $1 $name: didn't open"; continue; }
    back; adb exec-out screencap -p > back-$1-$name.png </dev/null
    if ! up; then fail "$V $1 $name: Back closed Abaco"; continue; fi
    if shown "$word"; then fail "$V $1 $name: Back left it open"; continue; fi
    back; if up; then fail "$V $1 $name: a second Back didn't leave Abaco"; else note "$V $1 $name: Back closes the sheet, Back again leaves Abaco"; fi
  done
done
adb shell am force-stop $PKG; adb shell wm size reset; adb shell wm density reset
adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -q "Process: $PKG" && fail "$V: crashed"
cat "$out" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
exit $FAIL
