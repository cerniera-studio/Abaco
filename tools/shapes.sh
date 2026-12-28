#!/usr/bin/env bash
# Every kind of Android phone at its standard settings (28 Dec 2026: Abaco was cramped on an S22
# Ultra and a Flip 7 though the Fold's shapes passed), then the Fold's own four shapes.
# Phones in dp: small 360 x 640, S22 Ultra 384 x 823, Flip 7 384 x 896, tall 412 x 915; a
# tablet 1280 x 800; the S22 again at the largest standard text (1.3). Each upright and turned.
# The four shapes of the Fold, in both modes. The Fold's glass in dp: cover 411 x 960, main
# 859 x 896. The emulator can't go past 1920 px, so densities are lowered to keep the dp.
# Landscape is the same glass turned (user_rotation). In every shape the sum, its answer and the
# keys (calculator), both values, the slide rule and the keys (Convert), or the subtotal, the
# tip's answers and the keys (Tip) must be in view at
# rest, and a row of keys must be at least 48 dp tall. The scientific keys belong to the main
# screen only.
PKG=com.cerniera.abaco

adb shell settings put system accelerometer_rotation 0

turn() { adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation "$1"; adb shell wm user-rotation lock "$1"; }
shape() { adb shell wm density "$2"; adb shell wm size "$1"; turn "$3"; sleep 3; }

check() {
  # Let a turn or fold finish laying out, then read the layout as it stands
  sleep 2
  for try in 1 2 3 4 5 6; do
    json=$(adb shell run-as $PKG cat files/layout.json 2>/dev/null)
    [ -n "$json" ] && break; sleep 1
  done
  python3 - "$1" "$2" "$json" <<'PY'
import sys, json
name, shape = sys.argv[1], sys.argv[2]
try:
    d = json.loads(sys.argv[3])
except Exception:
    print(f"::error::{name}: no layout recorded"); sys.exit(0)
vw, vh = d["view"]; il, it, ir, ib = d["insets"]; ox, oy = d["origin"]
need = {"calc": ("sum", "answer", "memory", "keys"), "tip": ("kinds", "from", "tip", "keys"), "currency": ("kinds", "from", "to", "rule", "past", "keys")}.get(d["mode"], ("kinds", "from", "to", "rule", "keys"))
bad, seen = [], []
for k in need:
    if k not in d["parts"]: bad.append(f"{k} not laid out"); continue
    l, t, r, b = d["parts"][k]
    l -= ox; r -= ox; t -= oy; b -= oy
    if l < 0 or t < 0 or r > vw or b > vh - ib + 1: bad.append(f"{k} at {[l, t, r, b]} leaves the view {vw}x{vh} (bottom bar {ib})")
    else: seen.append(k)
for f in d.get("faults", []): bad.append(f)
row_dp = d["keyRow"] / d["density"]
if row_dp < 48: bad.append(f"key rows only {row_dp:.0f} dp tall")
main = shape.startswith("main") or shape.startswith("tablet")
if d["main"] != main: bad.append(f"read as {'main' if d['main'] else 'cover'} screen")
lay = ("main" if d["main"] else "cover") + (", two panes" if d["wide"] else ", one column")
print(("::error::" if bad else "::notice::") + f"{name} ({lay}, key rows {row_dp:.0f} dp): " + ("; ".join(bad) if bad else ", ".join(seen) + f" in view {vw}x{vh}"))
PY
}

open_app() {
  adb shell run-as $PKG rm -f files/layout.json
  adb shell am force-stop $PKG
  local k=2; local m=$1; [ "$m" = tip ] && { k=9; m=convert; }; [ "$m" = currency ] && { k=0; m=convert; }
  adb shell am start -W -n $PKG/.MainActivity --es open "$m" --ei kind $k >/dev/null; sleep 5
}

# Currency in the pair and at the size that used to collide
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es open convert --ei kind 0 --es pair GBP,JMD --es type C18000~ >/dev/null; sleep 5; adb shell input keyevent KEYCODE_HOME; sleep 2

for s in "small-portrait 720x1280 320 0" "small-landscape 720x1280 320 1" "s22-portrait 768x1646 320 0" "s22-landscape 768x1646 320 1" \
         "flip-portrait 768x1792 320 0" "flip-landscape 768x1792 320 1" "tall-portrait 824x1830 320 0" "tall-landscape 824x1830 320 1" \
         "tablet-portrait 1920x1200 240 1" "tablet-landscape 1920x1200 240 0" "s22text-portrait 768x1646 320 0 1.3" "s22text-landscape 768x1646 320 1 1.3" \
         "cover-portrait 823x1920 320 0" "cover-landscape 823x1920 320 1" "main-portrait 1503x1568 280 0" "main-landscape 1503x1568 280 1"; do
  set -- $s
  name=$1
  adb shell settings put system font_scale "${5:-1.0}"
  # Ordinary phones as most are set up: three-button navigation, a 48 dp bar at the foot (the S22 Ultra
  # and the Flip 7 in his photos); the Fold's own shapes keep gestures, as his does
  case $name in cover-*|main-*) nav=gestural ;; *) nav=threebutton ;; esac
  adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.$nav || adb shell cmd overlay enable com.android.internal.systemui.navbar.$nav
  echo "navigation: $nav ($(adb shell cmd overlay list | grep -E 'navbar\.(threebutton|gestural)' | tr -s ' ' | tr '\n' ' '))"
  shape "$2" "$3" "$4"
  for m in calc convert currency tip; do
    open_app $m
    want=$([ "$4" = 0 ] && echo 0 || echo 1)
    # Turned or not is read from the window the app was given: its long side against the glass's.
    # (The rotation number alone misread a few times on the Pixel 6 profile.) A failed read is read
    # again before the screen is asked to turn again
    natural=$(echo "$2" | awk -Fx '{print ($1 > $2) ? 1 : 0}')
    for try in 1 2 3 4 5; do
      for r in 1 2 3; do
        turned=$(adb shell run-as $PKG cat files/layout.json 2>/dev/null | python3 -c "import sys,json;v=json.load(sys.stdin)['view'];print(int((v[0] > v[1]) != bool($natural)))" 2>/dev/null)
        [ -n "$turned" ] && break; sleep 2
      done
      [ "$turned" = "$want" ] && break
      echo "rotation not applied (try $try), asking again"
      turn 0; sleep 2; turn "$4"; sleep 4
      open_app $m
    done
    [ "$turned" = "$want" ] || echo "::error::$name: the screen never turned" | tee -a shapes.txt
    sleep 1
    adb exec-out screencap -p > "shot-shape-$name-$m.png"
    check "Abaco $m, $name" "$name" | tee -a shapes.txt
  done
done

adb shell wm user-rotation lock 0
adb shell settings put system font_scale 1.0
adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural 2>/dev/null
adb shell wm size reset; adb shell wm density reset
sleep 3
