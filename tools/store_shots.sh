#!/usr/bin/env bash
# Store pictures for Google Play (27 Dec 2026): the same screens in Visconti (night) and Avorio
# (day), with sums a person would really do, on the cover and the main screen. Run by store.yml,
# never by the build. Leaves shot-<theme>-<name>.png (store.yml names them store-...).
set -x
PKG=com.cerniera.abaco
source tools/emu.sh
adb install -r Abaco.apk
adb shell settings put system accelerometer_rotation 0
start() { adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity "$@" >/dev/null; sleep 4; }
cover() { adb shell wm density 320; adb shell wm size 823x1920; adb shell settings put system user_rotation 0; sleep 3; }
main() { adb shell wm density 300; adb shell wm size 1611x1680; adb shell settings put system user_rotation 0; sleep 3; }
turned() { adb shell settings put system user_rotation 1; sleep 4; }
# Hide the emulator's own icons: a clean status bar at 12:30, full battery and signal
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1230
adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
adb shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 -e mobile show -e datatype none -e level 4
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false

for theme in night day; do
  if [ $theme = night ]; then adb shell cmd uimode night yes; else adb shell cmd uimode night no; fi
  adb shell pm clear $PKG; sleep 2
  cover
  # The tape: a week's ordinary sums, then one half-typed so the live answer shows
  start --es open calc --es type "1250x1.2="
  start --es type "86.4x12.5%="
  start --es type "2000/3="
  start --es type "24.99x3="
  start --es type "0.1+0.2="
  start --es type "1499.99-120+"
  shot $theme-calc
  # Currency with its past year
  start --es open convert --ei kind 0 --es pair GBP,EUR --es type "C250"; sleep 6
  tap_text "Year"; sleep 3; shot $theme-currency
  # The slide rule: temperature, 68 °F is 20 °C
  start --es open convert --ei kind 3 --es type "C68"; sleep 3; shot $theme-rule
  # Tip: a dinner for three
  start --es open convert --ei kind 9 --es type "C86.4"; sleep 2
  tap_text "12.5%"; sleep 1; tap_text "+"; sleep 1; tap_text "+"; sleep 2; shot $theme-tip
  # The cover turned: tape and keys side by side
  start --es open calc --es type "1499.99-120+"; turned; shot $theme-calc-turned
  # The main screen: the scientific keys, and currency beside the keys
  main
  start --es open calc --es type "1499.99-120+"; sleep 2; shot $theme-main-calc
  start --es open convert --ei kind 0 --es pair GBP,USD --es type "C1200"; sleep 6; tap_text "Year"; sleep 3; turned; shot $theme-main-currency
done

# Foldable screenshots, at the exact shapes Play asks for (30 Dec 2026): unfolded 1:1 (1680 x 1680),
# unfolded 4:3 turned (1920 x 1440), folded 10:16 upright (1200 x 1920) and folded 16:10 turned
# (the same glass turned). Captured whole, so the framing is genuine
fold() { adb shell wm density "$2"; adb shell wm size "$1"; adb shell settings put system user_rotation "$3"; adb shell wm user-rotation lock "$3"; sleep 4; }
for theme in night day; do
  if [ $theme = night ]; then adb shell cmd uimode night yes; else adb shell cmd uimode night no; fi
  adb shell pm clear $PKG; sleep 2
  fold 823x1920 320 0
  start --es open calc --es type "1250x1.2="
  start --es type "86.4x12.5%="
  start --es type "2000/3="
  start --es type "24.99x3="
  start --es type "0.1+0.2="
  # Unfolded, square inner screen
  fold 1680x1680 300 0
  start --es open calc --es type "1499.99-120+"; sleep 2; shot $theme-fold-square-calc
  start --es open convert --ei kind 0 --es pair GBP,EUR --es type "C250"; sleep 6; tap_text "Year"; sleep 3; shot $theme-fold-square-currency
  # Unfolded, 4:3 inner screen turned
  fold 1440x1920 300 1
  start --es open convert --ei kind 0 --es pair GBP,USD --es type "C1200"; sleep 6; tap_text "Year"; sleep 3; shot $theme-fold-wide-currency
  start --es open calc --es type "1499.99-120+"; sleep 2; shot $theme-fold-wide-calc
  # Folded, the outer screen upright and turned
  fold 1200x1920 400 0
  start --es open calc --es type "1499.99-120+"; sleep 2; shot $theme-fold-cover-calc
  start --es open convert --ei kind 3 --es type "C68"; sleep 3; shot $theme-fold-cover-rule
  fold 1200x1920 400 1
  start --es open convert --ei kind 9 --es type "C86.4"; sleep 2; tap_text "12.5%"; sleep 1; tap_text "+"; sleep 1; tap_text "+"; sleep 2; shot $theme-fold-cover-turned-tip
done
adb shell am broadcast -a com.android.systemui.demo -e command exit
adb shell wm size reset; adb shell wm density reset; adb shell settings put system user_rotation 0
if crashed; then echo "::error::Abaco crashed"; exit 1; fi
exit 0
