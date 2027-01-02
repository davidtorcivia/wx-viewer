# Add a place

How a finished scene gets into the app: a **city** (one named town) or a **region** (all places of one kind of land). The scene is made in the art library, not here; its `BUILD.md` says how and what
"finished" means there. What arrives here is one file. Nothing else from that library is copied into this repository, for this one is public.

**State on 25 December 2026.** Cities: everything below works. Regions: all fifteen are in the app, see [A region](#a-region).

## What you need
- JDK 17 and the Android SDK 35, `ANDROID_HOME` set ([BUILDING.md](../BUILDING.md)).
- `node` with `playwright` and its Chromium, `NODE_PATH` set. No graphics chip and no phone.
- The art library, with a pack that its own check passes: `kit check <city> all` says "all tests passed", `kit build <city> pack` made `<city>.pack`.
- Which place it is for: latitude and longitude of its middle, and how many kilometres around it people should see it. A town 30 to 40, a large city 60 to 80. The nearest circle wins; outside
  all of them people get the picture of their region.

## A city, step by step

**1. Look.** Nothing is put in yet.
```sh
scripts/places/add <city>.pack --lat 39.95 --lon -75.17 --km 40 --check
```
The app's own reader opens the pack, its own press prints it (`KitCitiesTest`), and a browser turns the calls of the press into eight pictures: four hours of the city's own days, four weathers. It takes
some minutes and says in plain words what is **wrong** (the city stays out), what is **missing** (the app does without, but people see it: mend it as well) and what is good to know.
Without network add `--gradle='--offline'`.

**2. Look at the pictures**, `app/build/outputs/places/<city>/prints/`, each one large. They must be the prints that hang in the art library, in the same light, without words. Is one different, stop: either the
pack is old, or the app's press does something else than the web's. That is a fault in the press and is mended there, never by changing the city until it looks right.

**3. Put it in.** The same command without `--check`, and with the kit, whose own reader is the second witness for what is in the pack:
```sh
scripts/places/add <city>.pack --lat 39.95 --lon -75.17 --km 40 --kit <art library>/kit
```
It writes the pack, the same laid open for a quick first picture (`<city>.quick`), its finished first pictures (`<city>.looks`, printed with the kit: a minute or two) and its line in the catalogue (all in `app/src/main/assets/cities/`) and its check values (`app/src/test/resources/cities-golden.txt`), and runs every test that goes through the cities.
If one of them fails, all is taken out again and the test is named. `scripts/places/remove <city>` takes a city out at any later time, and lists what else speaks of it.

**4. Write down**, by hand:
- `CitiesTest.placesGetTheirCityAndOthersTheRiver`: a town near the edge of the new circle, and one just outside. If this test names a place in the new circle as having no city (Philadelphia is one of them), take another one
  far from every city in its stead, *before* step 3.
- `SettingChoiceTest.theCitiesKeepTheirCircles`: the city in both lists, and the land in which it lies.
- `scripts/ci/test_places.py`: the two lists of all cities.
- For a city of engine 2 or more, before step 3: `values-<city>.json.gz`, the numbers of the web press ([how](scene-packs.md#a-new-or-changed-city)).
- [app-size.md](app-size.md): the rows of the cities and of the open cities, the sums, and what is left of them.
- [scene-packs.md](scene-packs.md): how many packs there are, and which the press prints.

**5. Test and build** what CI will, as far as a machine without a phone can:
```sh
python3 -m unittest discover -s scripts/ci -p 'test_*.py'
bash ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assemblePreview
for apk in app/build/outputs/apk/preview/*.apk; do bash scripts/verify-preview-apk.sh "$apk"; done
python3 scripts/ci/check-app-size.py app/build/outputs/apk/preview/wx-viewer-arm*.apk
```

**6. Publish to Cloudflare R2** (so every installed app gets the new or updated city without waiting for an APK release):
```sh
scripts/places/publish --city <city> --dry-run      # asks the host what it has, and writes nothing, neither there nor here
scripts/places/publish --city <city>
scripts/places/publish --verify                     # five minutes later; only reads
```
This validates SHA-256/sizes, uploads the content-addressed `<city>.<version>.<sha12>.{pack,quick,looks}` blobs to R2 bucket `wx-places`, and updates `cities/catalogue.json` + `manifest.json` on `https://packs.disinfo.zone`.

**The lists always name every city, region and dress of the repository**, not only the one you ask for. So if another new place is committed and not published yet, nothing is uploaded, and the command that takes it along is printed: otherwise phones there would wait for a
file that nobody has. It also stops at a name that does not exist, and at a city of the kit without its `.quick` or `.looks`. A list that the host has otherwise than this repository goes up with whatever you name, and the output says so: after an upload that broke off, the next call mends the rest. Publish only when you are asked to, and **before** an app that knows the new place goes out: that app looks for it at once.

**7. Commit** on the branch you were given: pack, catalogue, check values, test, documents. Say in the message what the city weighs. Push only if you were told to. Then CI runs by itself.

### A new version of a city that is there
The same command; without `--lat --lon --km` it keeps its circle. The version must be higher; the kit counts it up with every build. Three things differ:
- **Boston** (`door`) is what the press itself is proved with. A new pack of it needs new prints and numbers from the web press in the same commit: [scene-packs.md](scene-packs.md#the-hand-of-the-press-and-how-it-is-proved).
- **A city that asks for engine 2 or more** needs new numbers of the web press in the same commit, `values-<city>.json.gz`: `CityValuesTest` says so if they are missing or of another pack ([how](scene-packs.md#the-hand-of-the-press-and-how-it-is-proved)).
- **The river** is a pack of an older press. `CityPackTest` takes it apart for what only such packs have, so it must stay what it is.

## What a place wears on some days
One small file a day, `<place>-<day>.dress`, goes in with the same `scripts/places/add`, any number at once: [holidays.md](holidays.md). **It fits one pack only.** After a new version of a city or a region `add` names the dresses that no longer fit; build them anew or take them out in the same commit,
for the tests fail until then and `publish` stops.

## When it says no
| it says | then |
| --- | --- |
| `needs engine 5` | the city uses a word that the kit knows and the app does not. Two ways: draw it without that word, or teach the app's press first, with a test against the web press (`CityValuesTest`), and then raise `CityPack.ENGINE`. Never raise the number alone: the city would be printed wrong, and nobody would hear of it |
| `Table: numbers.city.moon.path` | the moon's way has two points, or more of which each says when the moon is there: `[x, y, share of its time, 0 to 1]`. The web press takes others without a word and uses only two of them |
| `Table: ..` | this number is not as `CityNumbers` needs it; the name says where in the city it stands |
| `over the limit` | make the pack lighter. The limits are the owner's: 1.0 MB a city, 16 MB together; 4 MB a region, 48 MB together ([app size](app-size.md)) |
| `lacks this line` | somebody else's work is in the pack. Make sure that the app may carry it, then add the line to `Cities.txt` |
| `no room for the number`, `.. MB on the graphics chip` | mend the scene in the art library |
| `The tests .. fail with it` | read the test. It is right until the owner says otherwise |

**Try the pack early**, with step 1, as soon as the land stands and long before the city is beautiful. On 25 December 2026 ten packs made with the kit were tried. Three opened. Three were refused for words that
only a later press knew (Atlanta, Los Angeles and New York as they were drawn anew), four for the way of the moon.

## Done means
1. Step 3 ended without a word under "wrong", and nothing is left under "missing".
2. You have looked at all eight pictures, large, beside the prints of the art library.
3. Step 5 is green, and so is CI, where it runs: read the runs, do not guess.
4. The documents of step 4 are true again.
5. You have said what nobody has seen (below).

## What CI tests
- **Android** (`android.yml`), on every push. `build`: the scripts' own tests, all unit tests, lint, all app files; every city of the catalogue is in each of them, unchanged; the app and its cities are within their limits. Of a city by name it needs
  nothing: it opens in the middle of its circle (`CitiesTest`), every dot and word of it is what the kit packed (`CityPackTest`), all of it is read and printed on a chip of paper (`KitCitiesTest`). Then the device lanes test the rest of the app.
- **Press on a device** (`press.yml`), as soon as a pack changes. It holds four prints of Boston against the web press and runs Boston on an emulator. **It does not print the new city on a device.**

More: [android-ci.md](android-ci.md), [scene-packs.md](scene-packs.md).

## What no machine here can show
A real phone. Nobody knows from these tests how fast the city prints on a graphics chip, whether the phone has the memory, whether it gets warm, how a swipe feels under a finger, and how colours look on that glass. The pictures of step 1 are the app's
own calls, done by a browser, with Boston's hairs in the paper and without words, number and strip. Say so when you hand over, and let somebody look at a phone.

## The trial app for the client
1. **Which file.** `bash ./gradlew :app:assemblePreview` makes `app/build/outputs/apk/preview/wx-viewer-arm64-v8a.apk`, right for nearly every phone. CI has the same as the artifact `wx-viewer-phone-arm64-ci-key`. Never send the file that
   is for all phones, nor the debug app: both are several times as heavy.
2. **Whose key.** Those are signed with a key of the machine. Android refuses to put them over an app with another key; the old one must be removed first, with its settings. For somebody who already has the app make the update with
   `scripts/build-delivery-preview.sh` and the approved key ([BUILDING.md](../BUILDING.md)). If you do not have that key, say so and stop: never make another.
3. **What to do on the phone**, to be sent along: painted pages are on by default — search for the town and add it. Slide through the hours, once by day and once in the evening. In
   Android's settings "Remove animations" must give a still picture that is whole.
4. **What to ask**: does it come at once, does it follow the finger, does rain stand still anywhere, are all words easy to read, and is it beautiful.

The debug app has a screen "Living Boston" (hold a finger on its icon) with every weather to choose. It shows Boston only. Other cities are seen on their own page, in the weather that is there.

## A region
A region is one file, `<region>.sheets`, as the art library builds it. How the app uses it: [land-sheets.md](land-sheets.md).

**1. Put it in.** No circle: which places a region has, `SettingChoice.kt` says, and a city's circle goes before it.
```sh
scripts/places/add <region>.sheets --check      # only look
scripts/places/add <region>.sheets              # put in, or put a newer one in the place of the old
```
It writes the file and its line in the list (`app/src/main/assets/sheets/`), lets the app's own reader open every table and cut and its own press print two days of July and two of January on a chip of paper (`SheetPacksTest`), and takes all out
again if a test fails. A newer file keeps the `version` and the `bounds` that its line has. `scripts/places/remove` is for cities and [dresses](holidays.md) only: a place whose region goes has the plain page, and `SheetsTest` holds that all fifteen are there.

**2. Look at it.** A chip of paper does not see colours:
```sh
python3 -I scripts/sheets/look.py unpack <empty folder> <region>
SHEET_LOOK=<that folder> bash ./gradlew :app:testDebugUnitTest --tests '*SheetLookTest'
python3 -I scripts/sheets/look.py png <that folder>
```

**A new region**, one that is none of the fifteen: first the code, then the sheet, one region at a time.
1. Its name in `Setting` and its area in `SettingChoice` (with towns in `SettingChoiceTest`), its ridge for the strip in `SheetSkyline`, its title in `Sheets.LAND_TITLES`, and in `SheetPacksTest.theWeatherThatIsToldIsPrintedInEveryMonth` the weathers for which
   it has no light. `scripts/places/add` runs these tests, also with `--check`, and takes the sheet out again if the code does not know it.
2. `scripts/places/add <region>.sheets` as above, and its weight in [app-size.md](app-size.md).
3. When you are asked to publish: `scripts/places/publish --region <region>`, with `--dry-run` first and `--verify` after it. The same command publishes a newer sheet of an old region.

**No `--bounds` for it.** Which places a land has that the app knows by name, `SettingChoice` alone says: the app ignores a box for it, and `publish` refuses one. A box is a rectangle, and one round the Midwest would take Milwaukee, Detroit and Cincinnati from their
own lands. The first apps that fetched regions (until 2 January 2027) still obey a box. Only for a land that no app knows yet, and that no neighbour touches, `scripts/places/publish --add-region <region>.sheets --bounds <south> <west> <north> <east>`
puts it into the repository and on the host in one step; then the towns in the box get it without a new app. `SheetPacksTest.everySettingIsOneThatPlacesHave` fails from then on until the code knows the land too, so that must follow.

**The first apps with hosting refuse a list of regions over 32 MB** in sum, an old fault of `SheetFetcher`. They go on with the eleven they have and get no newer sheets of them either, until the app itself is updated. `publish` says so when the list is that long.
Ship the app with the mended fetcher before the first new region.
