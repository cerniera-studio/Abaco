#!/usr/bin/env bash
# Run by the emulator job: a sum typed and solved, the tape, the converter's kinds (Currency
# fetches live rates if the emulator is online), Tip, the settings sheet, then all four shapes in
# both modes. Fails on a crash.
set -x
PKG=com.cerniera.abaco
source tools/emu.sh

adb install -r Abaco.apk
adb logcat -c

start() { adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity "$@" >/dev/null; sleep 4; }

# The calculator: a few sums onto the tape, then one left half-typed so the live answer shows
start --es open calc --es type "12.4+8.95="
start --es type "21.35x15%="
start --es type "1/0="
shot calc-problem
start --es type "48/3+"
shot calc-typing
# Memory: the typed sum's answer into memory, then recalled into a new sum
tap_text "M+"; sleep 1; start --es type "2x"; tap_text "MR"; sleep 1; shot calc-memory

# The settings sheet
tap_text "Settings"; sleep 2; shot settings
adb shell input keyevent KEYCODE_BACK; sleep 1

# The converter: Currency, Area, Length, Temperature, Tip
for k in 0 1 2 3 9; do start --es open convert --ei kind $k; sleep 2; shot convert-$k; done
# Dragging the slide rule
start --es open convert --ei kind 2
# Across the middle of the rule, wherever it was laid out, from right to left
box=$(adb shell run-as $PKG cat files/layout.json | python3 -c "import sys,json;l,t,r,b=json.load(sys.stdin)['parts']['rule'];print(int(l+(r-l)*0.8),int(r-(r-l)*0.8),(t+b)//2)")
set -- $box
adb shell input swipe $1 $3 $2 $3 700; sleep 2; shot convert-dragged
tap_text "Inches"; sleep 2; shot convert-units
adb shell input keyevent KEYCODE_BACK; sleep 1

bash tools/shapes.sh

start --es open calc
adb logcat -d > app-log.txt
if crashed; then echo "::error::Abaco crashed"; exit 1; fi
