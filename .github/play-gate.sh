#!/usr/bin/env bash
# Google Play's rules for Abaco, read from the built release APK itself (24 Dec 2026, after Fold
# Widgets' gate), so nothing merged in from a library can slip through. Leaves play-test.apk, signed so
# an emulator will install it: with the upload key if it was there, else with a key made here and thrown away.
set -euo pipefail
APK=$(ls app/build/outputs/apk/release/*.apk | head -1)
BT="$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)"
bad=0
fail() { echo "::error::Play gate: $*"; bad=1; }

"$BT/aapt2" dump badging "$APK" > badging.txt
"$BT/aapt2" dump xmltree "$APK" --file AndroidManifest.xml > manifest.txt
target=$(sed -n "s/^targetSdkVersion:'\([0-9]*\)'.*/\1/p" badging.txt)
[ "${target:-0}" -ge 36 ] || fail "targets API ${target:-unknown}; Play needs 36"
for p in MANAGE_EXTERNAL_STORAGE QUERY_ALL_PACKAGES BIND_ACCESSIBILITY_SERVICE ACCESS_FINE_LOCATION READ_CONTACTS; do
  if grep -q "$p" manifest.txt; then fail "$p is in the manifest"; fi
done
if grep -q "application-debuggable" badging.txt; then fail "the build is debuggable"; fi
clear=$(grep "usesCleartextTraffic" manifest.txt || true)
if [ -z "$clear" ] || echo "$clear" | grep -qiE "true|0xffffffff"; then fail "unencrypted connections aren't refused"; fi
grep -q "dataExtractionRules" manifest.txt || fail "no backup rules"
ls app/build/outputs/bundle/release/*.aab > /dev/null || fail "no bundle was built"
# Nothing of the Kit's family parts merged in (27 Dec 2026 audit): no lookups of other apps, no service
# but the Quick Settings tile, and none of Partenza's calendar, place or TomTom code left in the dex
if grep -q "E: queries" manifest.txt; then fail "a <queries> block was merged in"; fi
services=$(awk '/E: service/{s=1;next} /E: /{s=0} s && /:name\(0x01010003\)="/{sub(/.*:name\(0x01010003\)="/,""); sub(/".*/,""); print; s=0}' manifest.txt | sort -u | paste -sd' ')
[ "$services" = "com.cerniera.abaco.AbacoTile" ] || fail "unexpected services: $services"
unzip -p "$APK" 'classes*.dex' > dex.bin
if grep -aqiE "api\.tomtom\.com|CalendarContract|getCurrentLocation" dex.bin; then fail "Partenza's calendar or location code is in the build"; fi
# With the upload key in the secrets, the bundle must come out signed with it
if [ -n "${RELEASE_STORE_FILE:-}" ]; then
  jarsigner -verify app/build/outputs/bundle/release/*.aab > /dev/null 2>&1 || fail "the bundle isn't signed"
fi

if "$BT/apksigner" verify "$APK" > /dev/null 2>&1; then cp "$APK" play-test.apk; else
  keytool -genkeypair -keystore throwaway.jks -storepass throwaway -keypass throwaway -alias t -keyalg RSA -validity 2 -dname CN=test 2>/dev/null
  "$BT/zipalign" -f -p 4 "$APK" aligned.apk
  "$BT/apksigner" sign --ks throwaway.jks --ks-pass pass:throwaway --out play-test.apk aligned.apk
fi
[ "$bad" = 0 ] && echo "::notice::Play gate: API $target, $(du -k "$APK" | cut -f1) KB, permissions: $(sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" badging.txt | sed 's/.*permission\.//' | paste -sd' ')"
exit $bad
