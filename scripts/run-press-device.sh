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
adb shell "rm -f $remote/page-failed-*" || true
set +e
timeout 2700 adb shell am instrument -w -r -e press true -e class zone.disinfo.wx.print.PressParityTest,zone.disinfo.wx.print.LiveRiverDeviceTest,zone.disinfo.wx.print.LivingPlaceDeviceTest,zone.disinfo.wx.print.RestingPageDeviceTest,zone.disinfo.wx.print.CityPressDeviceTest,zone.disinfo.wx.print.CityScreenDeviceTest,zone.disinfo.wx.sheet.SheetPressDeviceTest,zone.disinfo.wx.map.paint.PaintDeviceTest,zone.disinfo.wx.map.screen.PaintedMapDeviceTest,zone.disinfo.wx.ui.city.CityWeatherDeviceTest \
  -e additionalTestOutputDir "$remote" \
  zone.disinfo.wx.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | tee "$output/instrumentation.log"
result=${PIPESTATUS[0]}
set -e
# The times are worth having whether or not the pictures agree.
adb logcat -d -s PressBench:I PressParityTest:I River:I LiveRiverDeviceTest:I CityPress:I CityPressDeviceTest:I City:I CityScreenDeviceTest:I RestingPageDeviceTest:I PaintDeviceTest:I PaintedMapDeviceTest:I CityWeatherDeviceTest:I SheetPress:I SheetSource:I SeenPicture:I SheetPressDeviceTest:I Sheets:W paint:W AndroidRuntime:E > "$output/times.txt" || true
cat "$output/times.txt"
if [ "$result" != 0 ]; then
  # What the map, the chip and Android's drawing said: a failure here is seldom seen twice.
  adb logcat -d -v time > "$output/logcat.txt" || true
  grep -E "/(paint|Mbgl[^(]*|libEGL|EGL_emulation|OpenGLRenderer|HWUI|SurfaceTexture|BufferQueue[A-Za-z]*|GLConsumer|ImageConsumer|TestRunner|emuglGLESv2_enc) *\\(" "$output/logcat.txt" | tail -400 || true
fi
adb pull "$remote/." "$output/" || true
# Skipped tests also end in OK, so check-phase-tests.py looks at every result besides.
grep -qE '^OK \(43 tests\)' "$output/instrumentation.log" || result=1
if [ "$result" != 0 ]; then
  # Where only the log can be read: what stood on the glass when a test failed. "base64 -d" makes the picture of the lines between the marks.
  for picture in "$output"/page-failed-*.jpg; do
    [ -s "$picture" ] || continue
    echo "----- begin ${picture##*/} -----"
    base64 -w 160 "$picture"
    echo "----- end ${picture##*/} -----"
  done
fi
exit "$result"
