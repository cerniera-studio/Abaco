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
# Memory: 48 ÷ 3 = 16 into memory (M+), then 2 × MR = 32, with M 16 shown above the sum
start --es type "Z48/3=P2xR="
shot calc-memory

# The settings sheet
tap_text "Settings"; sleep 2; shot settings
adb shell input swipe 160 500 160 100 300; sleep 2; shot settings-feel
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

# On glass the size of the Fold's cover
adb shell wm density 320; adb shell wm size 823x1920; sleep 3
# Currency: the pair and amount in Mechack's screenshots, its past year, and finding a currency
start --es open convert --ei kind 0 --es pair GBP,JMD --es type "C18000~"; sleep 5; shot currency
tap_text "Year"; sleep 2; shot currency-year
box=$(adb shell run-as $PKG cat files/layout.json | python3 -c "import sys,json;l,t,r,b=json.load(sys.stdin)['parts']['past'];print((l+r)//2,t+(b-t)//3,int(l+(r-l)*0.7))")
set -- $box
(adb shell input swipe $1 $2 $3 $2 3500 &) ; sleep 2; shot currency-touch; sleep 3
tap_text "GBP"; sleep 2; shot currency-list
tap_text "Search name, code or country"; sleep 2; adb shell input text "jam"; sleep 2; shot currency-search
adb shell input keyevent KEYCODE_ENTER; sleep 3; shot currency-picked
start --es open convert --ei kind 0 --es pair JMD,BTC --es type "C1"; sleep 5; shot currency-small
start --es open convert --ei kind 0 --es pair JPY,GBP --es type "C5000"; sleep 5; tap_text "6 months"; sleep 2; shot currency-yen

# Every mark is felt: one drag along the rule must play many strokes, each as Abaco composed it
start --es open convert --ei kind 0 --es pair GBP,JMD --es type "C1009"; sleep 3
box=$(adb shell run-as $PKG cat files/layout.json | python3 -c "import sys,json;l,t,r,b=json.load(sys.stdin)['parts']['rule'];print(int(l+(r-l)*0.8),int(r-(r-l)*0.8),(t+b)//2)")
set -- $box
before=$(adb shell dumpsys vibrator_manager | grep -c "$PKG")
adb shell input swipe $1 $3 $2 $3 1500; sleep 1
adb shell dumpsys vibrator_manager > vibrator.txt 2>&1
felt=$(grep -c "$PKG" vibrator.txt); echo "::notice::Abaco's strokes on record: $before before the drag, $felt after"
grep "$PKG" vibrator.txt | tail -4 | cut -c1-420
[ "$felt" -ge 10 ] || echo "::error::the slide rule was hardly felt ($felt strokes)" | tee -a shapes.txt

# His other phone, an S22 Ultra: 384 dp wide at its default size
adb shell wm size 768x1640; adb shell wm density 320; sleep 3
start --es open convert --ei kind 0 --es pair GBP,JMD --es type "C1009"; sleep 4; shot s22
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 5; shot s22-turned
adb shell settings put system user_rotation 0; sleep 2

bash tools/shapes.sh

# The search on the turned cover, with the keyboard up
adb shell wm density 320; adb shell wm size 823x1920; adb shell settings put system user_rotation 1; sleep 3
start --es open convert --ei kind 0 --es pair GBP,JMD --es type "C18000"; sleep 4
tap_text "GBP"; sleep 2; tap_text "Search name, code or country"; sleep 2; adb shell input text "germ"; sleep 2; shot currency-search-turned
adb shell settings put system user_rotation 0; adb shell wm size reset; adb shell wm density reset; sleep 3

start --es open calc
adb logcat -d > app-log.txt
if crashed; then echo "::error::Abaco crashed"; exit 1; fi
# Anything cut, crowded or out of view on any phone fails the build (28 Dec 2026): passing on the
# Fold alone isn't passing
if grep -q "::error::" shapes.txt; then echo "::error::$(grep -c '::error::' shapes.txt) layout faults across the phones, see shapes.txt"; exit 1; fi
