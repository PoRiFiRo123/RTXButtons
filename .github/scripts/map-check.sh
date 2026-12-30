#!/usr/bin/env bash
# Run by .github/workflows/map-check.yml once the emulator is up.
set -u
mkdir -p out
adb install -r -g app/build/outputs/apk/debug/*.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/*.apk
adb logcat -c
adb shell am instrument -w -e class com.carlink.app.ui.rides.FreeMapDrawsTest \
  com.nishit.motoplay.test/androidx.test.runner.AndroidJUnitRunner | tee out/result.txt
adb logcat -d > /tmp/log.txt
grep -E "MapCheck|Mbgl|mbgl|MapLibre|OpenGL|EGL|AndroidRuntime|TestRunner|OkHttp" /tmp/log.txt | tail -1500 > out/log.txt
for n in riders_dark riders_light plain_texture plain_surface; do
  adb pull "/sdcard/Android/data/com.nishit.motoplay/files/$n.png" "out/$n.png" || true
done
grep -q "^OK (" out/result.txt
