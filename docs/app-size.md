# App size

All numbers are decimal megabytes (1 MB = 1,000,000 bytes). The default build since 30 December 2026 hosts all city packs, `.quick` caches, `.looks` first pictures, and regional land sheets on Cloudflare R2 + Worker (`https://packs.disinfo.zone`) instead of bundling them in the APK (`wx.bundlePlaces=false`, default; pass `-Pwx.bundlePlaces=true` to produce a fully offline bundled build). Nothing on this page was measured on a phone.

**Default hosted preview build (31 December 2026, `preview`, painted pages only, `wx.bundlePlaces=false`):**

| | arm64, packed as sent | arm64, on the phone | armv7, packed as sent | armv7, on the phone | limit, sent / on the phone |
| --- | ---: | ---: | ---: | ---: | ---: |
| the app (with catalogues, baseline profile, live wallpaper, offline pack shelf, no bundled packs) | **7.51** | **18.12** | **7.11** | **15.02** | 8 / 20 |
| bundled cities / open cities / first pictures / settings | 0.00 | 0.00 | 0.00 | 0.00 | hosted on `https://packs.disinfo.zone` |
| **together** | **7.51** | **18.12** | **7.11** | **15.02** | |

On Android 8 (which writes `classes.dex` out): 23.24 MB arm64, 20.14 MB armv7 (`check-app-size.py` warns only).

**Previous bundled state (28 December 2026, `-Pwx.bundlePlaces=true`, version 0.2.7-preview):**

**The app, its cities and its settings are counted apart.** Twenty scene packs are built in when bundled, 14.56 MB ([scene packs](scene-packs.md)), the same cities laid open, 28.16 MB, with their first pictures, 25.12 MB, and sixteen settings
for all places without a city, 41.36 MB ([land sheets](land-sheets.md)). **The settings more than double the bundled app: the arm64 file was 22.94 MB before them, 64.88 with them, and 75.54 with the first pictures — reduced to 18.36 MB installed (7.66 MB packed) once hosted on Cloudflare.**

| | arm64, packed as sent | arm64, on the phone | armv7, packed as sent | armv7, on the phone | limit, sent / on the phone |
| --- | ---: | ---: | ---: | ---: | ---: |
| the app without cities and settings | 7.42 | 17.98 | 7.01 | 14.88 | 8 / 20 |
| cities: Atlanta 0.98, Augusta 0.91, the river 0.89, San Diego 0.80, Phoenix 0.80, Los Angeles 0.79, New York 0.78, Minneapolis 0.77, Philadelphia 0.77, Dallas 0.75, Miami 0.72, Detroit 0.72, Boston 0.72, New Orleans 0.72, Denver 0.68, Houston 0.60, Washington 0.59, Seattle 0.58, San Francisco 0.52, Chicago 0.49 | - | 14.56 | - | 14.56 | - / 16, and 1 for each |
| the same laid open: Atlanta 2.05, Philadelphia 1.90, Minneapolis 1.79, Augusta 1.73, Phoenix 1.71, Los Angeles 1.69, Dallas 1.68, San Diego 1.59, New Orleans 1.55, Detroit 1.53, Denver 1.52, Miami 1.39, New York 1.38, Boston 1.27, Houston 1.18, Washington 1.12, Seattle 1.06, San Francisco 1.05, Chicago 0.93 | - | 28.16 | - | 28.16 | - / 32, and 2.5 for each |
| their first pictures: New York 2.57, Washington 1.57, Boston 1.55, Augusta 1.50, Seattle 1.47, Atlanta 1.45, Los Angeles 1.37, San Diego 1.29, Phoenix 1.26, Philadelphia 1.25, Miami 1.19, Denver 1.18, San Francisco 1.13, Houston 1.10, Chicago 1.09, Minneapolis 1.08, New Orleans 1.07, Detroit 1.03, Dallas 0.98 | - | 25.12 | - | 25.12 | - / 32, and 3 for each |
| settings: plains 3.91, lakes 3.77, marsh 3.48, rockies 3.13, southwest 2.85, south 2.78, maine 2.59, appalachia 2.49, midwest 2.47, hillcountry 2.26, northwest 2.19, hawaii 2.03, florida 2.02, greatbasin 2.01, alaska 1.87, california 1.52 | 41.18 | 41.36 | 41.18 | 41.36 | - / 48, and 4 for each |
| **together, added up from the rows** | **116.44** | **127.18** | **116.03** | **124.08** | |

**Who decided the limits: the owner.** On 25 December 2026 the owner wanted all cities in the app and allowed the size to grow for it. Since then 20 MB on the phone are for the app (it was 16, then 17.5),
up to 1.0 MB (1,000,000 bytes) for a city as before, and 8 MB for all cities together; it was 5, over which the sixth city would have gone.
The point is to keep things small, so whoever adds weight still says what weighs, and a limit is raised only when the owner says so.

**On 2 January 2027 the owner let the sums grow for more cities and regions** ("Lift the app limit as needed"): **16 MB for all cities** (it was 8), **32 MB for them laid open** (16; 28 at first, until the twentieth city), **32 MB for their first pictures** (16) and
**48 MB for all settings** (32). Since the places are hosted, these four sums hold only the repository and the app that has everything built in; no phone fetches them all. **The limit of each single file stayed as it was**, for that is what a phone
fetches: 1 MB a city, 2.5 MB laid open, 3 MB of first pictures, 4 MB a setting.

**The open cities** came on 28 December, when the owner asked for a dramatically quicker first picture. They are ten megabytes that say nothing new, and spare each phone seconds of unpacking. 2.5 MB for one and, until January, 16 MB for all
were set by whoever did the work, after the owner's word that limits may be lifted as needed. When the cities are fetched from a host, they can go.

**The first pictures** (`<city>.looks`) came the same evening, when the owner found the first picture still too slow, and its edges soft. They are finished prints of the same 37 hours and weathers that each pack holds small, sharp enough for the whole page, so that a
page is right at once and not only when the press has printed. 3 MB for one and, until January, 16 MB for all were set by whoever did the work, on the same word of the owner. New York weighs most, for it has two sets: a tall phone sees more of its street.

**The settings** came the same day as the limits of the cities: the owner wants them all in the app and lets it grow for them until they are fetched from a server. 4 MB for one and, until January, 32 MB for all were then set by whoever directed the work.

What is left: 6.64 MB for settings, 1.44 MB for more cities, 3.84 MB for them laid open, 6.88 MB for their first pictures, 2.02 MB on the phone for the app, 0.58 MB as sent. **Atlanta has 23,957 bytes left under its limit.**

How it came here (arm64, without cities, packed / on the phone): 5.83 / 15.69 before the packs and the code for them, 5.84 / 15.71 with that code, 6.61 / 16.72 with the painted map,
7.16 / 17.51 with the city's page and the press, 7.20 / 17.56 with the press for weather fronts, a city's own clouds and lit windows, 7.31 / 17.78 with the press for land sheets,
7.40 / 17.94 with the pages for plumes, alerts, places and settings.

## What a phone keeps
What is fetched lies in the app's own files, and there are limits for that too. They are no part of the app's size.

| | at most | that is |
| --- | ---: | --- |
| cities, with all that lies beside them (`CityStore`) | 80 MB | twenty of today's weight, 3.7 MB each |
| settings (`SheetStore`) | 64 MB | fifteen of 4 MB, and one more that comes in the place of an older one |
| [dresses](holidays.md) (`Dresses`) | 8 MB | more than sixty of the heaviest; each goes when its day is over |

Nobody gets there who does not keep nearly all of them for a journey. If room is needed, the longest unused goes, a city always with its `.quick` and `.looks`, and never what is on the screen. 50 MB of the phone stay free in any case.
`CityStoreTest` and `SheetHostedTest` hold that everything in the repository fits.

## Which file to install

Before the cities lay open, which adds ten megabytes to each file. With all seven packs (six cities and the river) and eleven settings:

| file | for | version code | size of the file, and on the phone | packed, as sent |
| --- | --- | ---: | ---: | ---: |
| `wx-viewer-arm64-v8a.apk` | **nearly every phone of today** | 102 | 54.23 | 43.41 |
| `wx-viewer-armeabi-v7a.apk` | old 32-bit phones | 101 | 51.13 | 43.00 |
| `wx-viewer-x86_64.apk`, `wx-viewer-x86.apk` | emulators, some Chromebooks | 104, 103 | 54.50, 54.46 | 43.55, 43.61 |
| `app-preview.apk` | everything: tests, and when nobody knows the phone | 100 | 85.74 | 54.15 |

"On the phone" is for Android 9 and later. **Android 8, the oldest the app runs on, takes 5.05 MB more**, for it writes the code out in any case:
without cities and settings arm64 23.00 and armv7 19.89, with them 59.28 and 56.18. The arm64 app is over the limit there (see [the gate](#the-gate)).

Before 24 December only the last one existed: 45.34 MB, and 49.18 MB on the phone with the copy of the code that Android makes.

From CI: open the run, download the artifact `wx-viewer-phone-arm64-ci-key`. It is a ZIP of about 43 MB; open it on the phone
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
English). That was before the packs, the painted map and the page; the bundle was 22.94 MB before the settings. It was not built again with them, and what a store makes of it was not computed again.

## What weighs what

This and the next tables were made on 24 December, just before the packs, the painted map and the city's page came in. They show what the choices rest on, not the weights of today:
of the arm64 file there are now 11.36 libraries, 5.05 code, 0.71 assets without cities, 0.68 resources.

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

`scripts/ci/check-app-size.py` prints the table of the parts and fails when a file for a phone, without its cities and settings, is over 8 MB as sent or
over 20 MB on the phone, or does not hold libraries for exactly one processor type. It also fails when a city is over 1.0 MB or all cities
together are over 16 MB, an open city over 2.5 MB or all of them over 32 MB, first pictures over 3 MB or all of them over 32 MB, a setting over 4 MB or all settings over 48 MB, or a [dress](holidays.md) over 120 KB or all dresses over 32 MB, and names the heaviest. CI runs it on both ARM files after each build.
**The default build has no cities, no settings and no dresses, so there the gate says nothing about them**; it does in a build with `-Pwx.bundlePlaces=true`. The files themselves are held on every push by the unit tests: `CitiesTest` the packs, `QuickPackTest` each `.quick` and
`.looks`, `SheetsTest` the settings, `DressCatalogueTest` the dresses, of which one over a city may have only 100 KB. The sums of `.quick` and `.looks` are held by the gate alone.

**Open question for the owner: does the limit on the phone hold for Android 8 too?** There the arm64 app without cities and settings is over it:
23.00 MB; armv7, the file for just these old phones, is not (19.89). The gate shows this in a line of its own and warns, but
does not fail. Packed code would help there and cost weight on every newer Android; that was reckoned at 19.5 MB before the page came and has not been since.

```sh
bash gradlew :app:assemblePreview
python3 scripts/ci/check-app-size.py app/build/outputs/apk/preview/wx-viewer-arm*.apk
```

The goal is 4 MB to download and 6 MB on the phone. MapLibre alone is more than that on the phone, so the goal needs our own map:
[without MapLibre](without-maplibre.md).
