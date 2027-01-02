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
# Every city of the catalogue is verified; when packs are bundled into the APK (wx.bundlePlaces=true)
# every city's .pack/.quick/.looks must match its catalogue SHA-256, and when hosted on Cloudflare R2
# (default) the catalogue itself must be intact with no stray partial pack binaries inside the APK.
cities=$(unzip -p "$apk" assets/cities/catalogue.json | grep -oE '"city": *"[a-z0-9_-]+"' | grep -oE '[a-z0-9_-]+"$' | tr -d '"')
bundled_cities=$(grep -c '^assets/cities/.*\.pack$' <<< "$entries" || true)
for city in door $cities; do
  told=$(unzip -p "$apk" assets/cities/catalogue.json | grep -E "\"city\": *\"$city\"" | grep -oE '"sha256": *"[0-9a-f]{64}"' | grep -oE '[0-9a-f]{64}' || true)
  if [ -z "$told" ]; then
    echo "Preview catalogue is missing a valid sha256 for city $city" >&2
    exit 1
  fi
  if [ "$bundled_cities" -gt 0 ]; then
    here=$(unzip -p "$apk" "assets/cities/$city.pack" 2>/dev/null | sha256sum | cut -d' ' -f1 || true)
    if [ "$told" != "$here" ]; then
      echo "Preview does not carry the city $city as its catalogue tells it" >&2
      exit 1
    fi
  fi
done
if [ "$bundled_cities" -gt 0 ]; then
  if [ "$bundled_cities" != "$(wc -w <<< "$cities")" ]; then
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
elif grep -qE '^assets/cities/.*\.(quick|looks)$' <<< "$entries"; then
  echo "Hosted preview unexpectedly contains city .quick or .looks binaries without packs" >&2
  exit 1
fi
# The same for the settings of all other places.
lands=$(unzip -p "$apk" assets/sheets/catalogue.json | grep -oE '"land": *"[a-z0-9_-]+"' | grep -oE '[a-z0-9_-]+"$' | tr -d '"')
bundled_lands=$(grep -c '^assets/sheets/.*\.sheets$' <<< "$entries" || true)
for land in plains $lands; do
  told=$(unzip -p "$apk" assets/sheets/catalogue.json | grep -E "\"land\": *\"$land\"" | grep -oE '"sha256": *"[0-9a-f]{64}"' | grep -oE '[0-9a-f]{64}' || true)
  if [ -z "$told" ]; then
    echo "Preview catalogue is missing a valid sha256 for setting $land" >&2
    exit 1
  fi
  if [ "$bundled_lands" -gt 0 ]; then
    here=$(unzip -p "$apk" "assets/sheets/$land.sheets" 2>/dev/null | sha256sum | cut -d' ' -f1 || true)
    if [ "$told" != "$here" ]; then
      echo "Preview does not carry the setting $land as its list tells it" >&2
      exit 1
    fi
  fi
done
if [ "$bundled_lands" -gt 0 ] && [ "$bundled_lands" != "$(wc -w <<< "$lands")" ]; then
  echo "Preview contains a setting that its list does not name" >&2
  exit 1
fi
# And for what a place wears on some days. An app without any has an empty list, never none.
days=$(unzip -p "$apk" assets/dresses/dresses.json)
if ! grep -q '"dresses": \[' <<< "$days"; then
  echo "Preview is missing its list of dresses" >&2
  exit 1
fi
dresses=$(sed -nE 's/.*"place": "([a-z0-9_-]+)".*"day": "([a-z0-9]+)".*"sha256": "([0-9a-f]{64})".*/\1-\2 \3/p' <<< "$days")
bundled_dresses=$(grep -c '^assets/dresses/.*\.dress$' <<< "$entries" || true)
if [ "$bundled_dresses" -gt 0 ]; then
  if [ "$bundled_dresses" != "$(grep -c . <<< "$dresses" || true)" ]; then
    echo "Preview does not contain the dresses that its list names" >&2
    exit 1
  fi
  while read -r dress told; do
    if [ "$told" != "$(unzip -p "$apk" "assets/dresses/$dress.dress" 2>/dev/null | sha256sum | cut -d' ' -f1 || true)" ]; then
      echo "Preview does not carry the dress $dress as its list tells it" >&2
      exit 1
    fi
  done <<< "$dresses"
fi
# The proving city and the prints it is held against lie with the device tests.
if grep -qE '^assets/press/(proving|boston)|proving[^/]*\.pack$' <<< "$entries"; then
  echo "Preview contains what belongs to the tests" >&2
  exit 1
fi
badging=$("$build_tools/aapt2" dump badging "$apk")
printf '%s\n' "$badging" | sed -n '1,3p'
sha256sum "$apk"
