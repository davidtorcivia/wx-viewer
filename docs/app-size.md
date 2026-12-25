# App size

All numbers are decimal megabytes (1 MB = 1,000,000 bytes), read from files built on 24 December 2026 (version 0.2.7-preview,
`preview` build). Nothing on this page was measured on a phone.

**Since then the painted map came in** (its paint, its land, its letters): the app without cities is now 6.61 as sent and 16.72 on the phone (arm64), 6.20 and
13.62 (armv7). The tables below are from before it, except where they say otherwise. The owner allows **17.5 MB on the phone until MapLibre is replaced**; it was 16.

**The app and its cities are counted apart.** Five scene packs are built in for now, 4.66 MB, until it is decided where they are hosted
([scene packs](scene-packs.md)). The tables below are the app without them.

| arm64 file | packed, as sent | on the phone |
| --- | ---: | ---: |
| before the packs and the code for them | 5.83 | 15.69 |
| the app without cities | 5.84 | 15.71 |
| cities: Atlanta 1.00, Los Angeles 0.99, New York 0.94, the river 0.89, Augusta 0.84 | 4.64 | 4.66 |
| **together** | **10.48** | **20.37** |

**Atlanta has 1,505 bytes left under its limit of 1,000,000**, and all five together 0.34 MB under theirs.

Since the city's page came, the press, its pictures (0.24 MB) and the page are in the app: installed without cities it is 17.49 MB of 17.50, packed 7.16 of 8. **0.006 MB are left**, so whatever comes next must first take something away. Boston (0.71 MB) lies in the debug build alone.
**All six cities together would be 5.38 MB, over the limit of 5 MB**, which stays; so either packs are hosted, or one of the older ones goes, before Boston ships.

## Which file to install

| file | for | version code | size of the file | packed, as sent | on the phone |
| --- | --- | ---: | ---: | ---: | ---: |
| `wx-viewer-arm64-v8a.apk` | **nearly every phone of today** | 102 | 15.71 | 5.84 | 15.71 |
| `wx-viewer-armeabi-v7a.apk` | old 32-bit phones | 101 | 12.61 | 5.43 | 12.61 |
| `wx-viewer-x86_64.apk`, `wx-viewer-x86.apk` | emulators, some Chromebooks | 104, 103 | 15.97, 15.93 | 5.98, 6.04 | the same |
| `app-preview.apk` | everything: tests, and when nobody knows the phone | 100 | 47.21 | 16.58 | 47.21 |

"On the phone" is for Android 9 and later. **Android 8, the oldest the app runs on, takes 3.86 MB more**, for it writes the code out in any case:
arm64 19.56, armv7 16.46 before the painted map, 20.83 and 17.73 with it: over the limit (see [the gate](#the-gate)).

Before, only the last one existed: 45.34 MB, and 49.18 MB on the phone with the copy of the code that Android makes.

From CI: open the run, download the artifact `wx-viewer-phone-arm64-ci-key`. It is a ZIP of about 10 MB; open it on the phone
with the Files app and tap the app file in it. If Android says that the app does not fit this phone, take
`wx-viewer-old-phone-armv7-ci-key`.

- Files from CI are signed with a key that is made anew in each run. They cannot replace each other or a delivered preview:
  Android refuses, and the old app must be removed first, with its settings and saved data. For updates send what
  `scripts/build-delivery-preview.sh` makes ([BUILDING.md](../BUILDING.md)).
- Android never goes back to a lower version code. From the universal file to the arm64 file of the same version it goes, the other
  way only with the next version. The code is `versionCode` in `app/build.gradle.kts` times ten, plus the place of the type, so
  every file of a later version is above every file of an earlier one, and a store prefers x86 over ARM on an x86 device.
- Debug and benchmark builds stay one universal file under their old names.

An App Bundle for a store: `bash gradlew :app:bundlePreview`, or `bundleRelease` with a key. It needs a call of its own, for the
Android plugin 8.10 fails when the files for each type are asked for at the same time; the build says so. From this bundle a store
would send 5.74 MB to an arm64 phone with Android 15, which become 15.51 MB there (bundletool 1.18.0, for one screen density and
English).

## What weighs what

This and the next table were made just before the packs came in, so they are 0.02 MB below the ones above.

The arm64 file:

| | in the file, on the phone | packed |
| --- | ---: | ---: |
| MapLibre, `libmaplibre.so` | 11.35 | 3.60 |
| Code, `classes.dex` | 3.84 | 1.89 |
| - of it Compose and its parts | 1.40 of 3.20 | |
| - our own | 0.79 of 3.20 | |
| - only for MapLibre (its classes, OkHttp, Okio, Gson) | 0.38 of 3.20 | |
| Resources: our typeface 0.11, widget picture 0.03, MapLibre's pictures 0.10, words 0.18 | 0.44 | 0.31 |
| Licences, start profile, manifest, a small library for outlines, file list | 0.05 | 0.03 |

The parts of the code are counted by class; 3.20 of the 3.84 MB belong to a class, the rest are shared tables of names.

## Packed or not

A library or code that is packed in the app file must be written out by Android before it can run, so it lies on the phone twice.
Not packed, it runs from the app file itself, and nothing has to be unpacked at the first start. For arm64:

| | app file | sent as a ZIP | on the phone |
| --- | ---: | ---: | ---: |
| **neither packed (chosen)** | 15.69 | **5.83** | **15.69** |
| code packed, library not (as before) | 13.74 | 5.83 | 17.58 |
| both packed | 5.98 | 5.98 | 21.19 |

The limits were then 8 MB to download and 16 MB on the phone. On Android 9 and later only the first row keeps both. **On Android 8 no row does**:
19.53, 17.58 and 21.19 MB. The first row costs nothing on the way, because CI hands out a ZIP anyway and a store packs what it sends. It
costs 9.7 MB only when somebody sends the bare app file by another way. So never send the bare file: the delivery script makes
`wx-viewer-phone-arm64.zip` for this.

- "On the phone" is the app file plus what must be written out. Android 9 and later write out packed code only; Android 8 always
  writes out the code, so there the first row is 3.84 MB more. This is how we know Android to work; it is computed, not seen on a phone.
- Android also makes machine code from the parts of the app that are used most, and the app keeps up to about 100 MB of weather and maps.
  Settings on the phone will show these too.
- That it starts faster follows from what Android need not do. It has not been measured.

## What else was looked at

Sizes on the phone / packed, in KB (1 KB = 1,000 bytes).

| | before | after | |
| --- | ---: | ---: | --- |
| Files libraries bring along that nothing reads: OkHttp's list for cookies, Kotlin's reflection tables and debugger, version marks, three copies of the Apache licence | 66 / 66 | 0 | removed in `unusedFiles`; the licence itself stays in the assets |
| An empty map style from an earlier repair | 0.04 | 0 | removed, nothing opened it |
| Dependencies | | | none adds weight without use: `ui-tooling-preview` and `lifecycle-viewmodel-compose` are not used, but the shrinker leaves nothing of them |
| Icon library | 28 icons used | | the shrinker keeps these 28 only. The library costs build time, not size |
| Classes moved into one package (`-repackageclasses`) | 3,842 / 1,894 | 3,816 / 1,938 | not taken: 26 KB less on the phone, 44 KB more to download |
| Words of AndroidX and MapLibre in 86 languages | 180 / 48 | 32 / 9 | not taken: the app itself is English only, but TalkBack's "selected", "on" and the map's own notes would change to English for others. 147 KB on the phone, if this is wanted: `androidResources.localeFilters` |
| MapLibre's compass, pins and location dot, never shown | 57 / 57 | | they stay: its code names them, and the shrinker does not obey `tools:discard` for such pictures |
| Our typeface | 107 / 107 | | needed as it is: names of places in all Latin alphabets, all weights |
| Keep rules | | | we have none. MapLibre's own keep its map objects and parts of Gson, at most 0.1 MB; its library calls them by name |
| Our own dead code | | | the shrinker leaves it out. The press of the river is not in this file: only debug builds show it |

## The gate

`scripts/ci/check-app-size.py` prints the table of the parts and fails when a file for a phone, without its cities, is over 8 MB as sent or
over 17.5 MB on the phone, or does not hold libraries for exactly one processor type. It also fails when a city is over 1.0 MB or all cities
together are over 5 MB, and names the heaviest. CI runs it on both ARM files after each build.

**Open question for the owner: does the limit on the phone hold for Android 8 too?** There the app without cities is over it:
20.83 MB (arm64) and 17.73 MB (armv7). It was over it before the files were split, too. The gate shows this in a line of its own and warns, but
does not fail, and the limit has not been changed. Two ways out, both computed and not built:

- armv7, the file for just these old phones: with its code packed it would be about 14.5 MB on every Android, instead of 12.6 and 16.5.
- arm64: packed code gives 17.58 MB on every Android, still too much. Only leaving MapLibre out brings it under the limit. Both amounts are from before the painted map, which adds about 1 MB.

```sh
bash gradlew :app:assemblePreview
python3 scripts/ci/check-app-size.py app/build/outputs/apk/preview/wx-viewer-arm*.apk
```

**There are only 0.006 MB left on the phone, cities not counted.** The river scene, or the land and letters of the painted map (0.9 MB), go over the
limit as long as MapLibre is in the app. Then the gate must fail; do not raise the limit without asking the owner.

The goal is 4 MB to download and 6 MB on the phone. MapLibre alone is more than that on the phone, so the goal needs our own map:
[without MapLibre](without-maplibre.md).
