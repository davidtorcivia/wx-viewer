#!/usr/bin/env bash
set -euo pipefail
apk=$1
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
test -n "$sdk"
build_tools="$sdk/build-tools/35.0.0"
"$build_tools/apksigner" verify --verbose --print-certs "$apk"
"$build_tools/zipalign" -c -P 16 4 "$apk"
manifest=$("$build_tools/aapt2" dump xmltree "$apk" --file AndroidManifest.xml)
if grep -q 'BenchmarkFixtureActivity\|E: profileable' <<< "$manifest"; then
  echo "Preview contains benchmark-only manifest entries" >&2
  exit 1
fi
if grep -qE 'android:debuggable.*(=true|0xffffffff)' <<< "$manifest"; then
  echo "Preview is unexpectedly debuggable" >&2
  exit 1
fi
entries=$(unzip -Z1 "$apk")
if grep -q '^assets/benchmark-' <<< "$entries"; then
  echo "Preview contains benchmark fixture assets" >&2
  exit 1
fi
# Every city of the catalogue is in the file as the catalogue tells it, Boston among them, and no pack is there that it does not name.
cities=$(unzip -p "$apk" assets/cities/catalogue.json | grep -oE '"city": *"[a-z0-9_-]+"' | grep -oE '[a-z0-9_-]+"$' | tr -d '"')
for city in door $cities; do
  told=$(unzip -p "$apk" assets/cities/catalogue.json | grep -E "\"city\": *\"$city\"" | grep -oE '"sha256": *"[0-9a-f]{64}"' | grep -oE '[0-9a-f]{64}' || true)
  here=$(unzip -p "$apk" "assets/cities/$city.pack" 2>/dev/null | sha256sum | cut -d' ' -f1 || true)
  if [ -z "$told" ] || [ "$told" != "$here" ]; then
    echo "Preview does not carry the city $city as its catalogue tells it" >&2
    exit 1
  fi
done
if [ "$(grep -c '^assets/cities/.*\.pack$' <<< "$entries")" != "$(wc -w <<< "$cities")" ]; then
  echo "Preview contains a city that its catalogue does not name" >&2
  exit 1
fi
# Every city that the kit drew also lies open beside its pack, or its first picture takes seconds.
kit=$(unzip -p "$apk" assets/cities/catalogue.json | grep -E '"kind": *"kit"' | grep -oE '"city": *"[a-z0-9_-]+"' | grep -oE '[a-z0-9_-]+"$' | tr -d '"' | sort)
if [ "$(sed -nE 's#^assets/cities/(.*)\.quick$#\1#p' <<< "$entries" | sort)" != "$kit" ]; then
  echo "Preview does not carry every city laid open" >&2
  exit 1
fi
if [ "$(sed -nE 's#^assets/cities/(.*)\.looks$#\1#p' <<< "$entries" | sort)" != "$kit" ]; then
  echo "Preview does not carry the first pictures of every city" >&2
  exit 1
fi
# The same for the settings of all other places.
lands=$(unzip -p "$apk" assets/sheets/catalogue.json | grep -oE '"land": *"[a-z]+"' | grep -oE '[a-z]+"$' | tr -d '"')
for land in plains $lands; do
  told=$(unzip -p "$apk" assets/sheets/catalogue.json | grep -E "\"land\": *\"$land\"" | grep -oE '"sha256": *"[0-9a-f]{64}"' | grep -oE '[0-9a-f]{64}' || true)
  here=$(unzip -p "$apk" "assets/sheets/$land.sheets" 2>/dev/null | sha256sum | cut -d' ' -f1 || true)
  if [ -z "$told" ] || [ "$told" != "$here" ]; then
    echo "Preview does not carry the setting $land as its list tells it" >&2
    exit 1
  fi
done
if [ "$(grep -c '^assets/sheets/.*\.sheets$' <<< "$entries")" != "$(wc -w <<< "$lands")" ]; then
  echo "Preview contains a setting that its list does not name" >&2
  exit 1
fi
# The proving city and the prints it is held against lie with the device tests.
if grep -qE '^assets/press/(proving|boston)|proving[^/]*\.pack$' <<< "$entries"; then
  echo "Preview contains what belongs to the tests" >&2
  exit 1
fi
badging=$("$build_tools/aapt2" dump badging "$apk")
printf '%s\n' "$badging" | sed -n '1,3p'
sha256sum "$apk"
