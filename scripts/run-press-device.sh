#!/usr/bin/env bash
# Print on this device with the chip and with the processor, compare, and time both. Works on an emulator and on a phone.
set -euo pipefail
debug_apk=$(realpath "$1")
tests_apk=$(realpath "$2")
output=$(realpath -m "$3")
remote=/sdcard/Android/media/zone.disinfo.wx/press
mkdir -p "$output"
adb install -r "$debug_apk"
adb install -r -t "$tests_apk"
adb logcat -c || true
set +e
# For now: the parting of map and paint fails in every second run or so. Until its cause is known it is tried apart as well.
for i in 1 2 3 4 5; do
  timeout 200 adb shell am instrument -w -r -e press true \
    -e class zone.disinfo.wx.map.paint.PaintDeviceTest#aGlassThatStaysEmptyIsPartedAndTheMapIsStillThere \
    zone.disinfo.wx.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | grep -E "stack=|^OK|^Tests run" | sed "s/^/PARTING $i: /"
done
adb logcat -d -v time | grep -E "/(paint|Mbgl[^(]*|libEGL|EGL_emulation|OpenGLRenderer|HWUI|SurfaceTexture|BufferQueue[A-Za-z]*|TestRunner) *\(" | sed 's/^/PARTING /' | tail -300
timeout 1800 adb shell am instrument -w -r -e press true -e class zone.disinfo.wx.print.PressParityTest,zone.disinfo.wx.print.LiveRiverDeviceTest,zone.disinfo.wx.print.LivingPlaceDeviceTest,zone.disinfo.wx.map.paint.PaintDeviceTest,zone.disinfo.wx.map.screen.PaintedMapDeviceTest \
  -e additionalTestOutputDir "$remote" \
  zone.disinfo.wx.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | tee "$output/instrumentation.log"
result=${PIPESTATUS[0]}
set -e
# The times are worth having whether or not the pictures agree.
adb logcat -d -s PressBench:I PressParityTest:I River:I LiveRiverDeviceTest:I PaintDeviceTest:I PaintedMapDeviceTest:I paint:W AndroidRuntime:E > "$output/times.txt" || true
cat "$output/times.txt"
if [ "$result" != 0 ]; then
  # What the map, the chip and Android's drawing said: a failure here is seldom seen twice.
  adb logcat -d -v time > "$output/logcat.txt" || true
  grep -E "/(paint|Mbgl[^(]*|libEGL|EGL_emulation|OpenGLRenderer|HWUI|SurfaceTexture|BufferQueue[A-Za-z]*|GLConsumer|ImageConsumer|TestRunner|emuglGLESv2_enc) *\\(" "$output/logcat.txt" | tail -400 || true
fi
adb pull "$remote/." "$output/" || true
# Skipped tests also end in OK, so check-phase-tests.py looks at every result besides.
grep -qE '^OK \(13 tests\)' "$output/instrumentation.log" || result=1
exit "$result"
