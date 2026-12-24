# Scene packs

A city's scene is one file, a pack: blocks, numbers, words, licences and one small first picture. Hours and weathers are printed
from it on the phone. This page says how the app gets, checks, keeps and hands over packs. The code is in `city/` and, for the
screen, in `print/ScenePress.kt` and `print/LivingPlace.kt`.

**State on 24 December 2026.** Five packs, version 2 of each city, are built into the app and read by it. **No screen shows a city yet**: the shared engine
that prints packs is not here, so every place would show the river, and today only the debug app shows the river at all. Nothing is
downloaded. No phone and no emulator has opened a pack.

## What is in a pack

The kit's `PACK.md` is the word on the format. The app reads: `first` (a small noon picture), `moods` (colours of other hours for it), `text`
(numbers, words), `sheets` (blocks: loads and numbers, a byte a dot), `webp` (clouds). A text named `dots/<x>` belongs to `sheets/<x>`: single
dots that are laid in after the numbers have been grown by two dots. `CityPack.sheets` does that by itself.

## The parts

| file | what it does |
| --- | --- |
| `PlaneCoder.kt` | unpacks the kit's own coding, with exactly the kit's numbers |
| `CityPack.kt` | opens a file and gives its parts, or refuses it by name |
| `CityCatalogue.kt` | which cities there are, where, which version, size and checksum |
| `CityStore.kt` | the fetched packs on the phone |
| `CityFetcher.kt` | brings packs and the catalogue from a host |
| `Cities.kt` | the door: place in, opened pack or nothing out. **`CityHost.ADDRESS` in it is the only place where an address is set** |

## Which city

`assets/cities/catalogue.json` lists city, name, version, format, engine, size, SHA-256, and a circle: `lat`, `lon`, `km`. The phone
measures the distance from the place that is shown to the middle of each circle. The nearest circle that holds it wins; outside all
circles it is the river. The circles are a first proposal (Los Angeles 80 km, Atlanta and New York 60, Augusta in Georgia 40) and can be
changed in this one file.

No place is sent anywhere, not even rounded. But when packs are hosted, **whoever hosts them sees which city's file an internet address
asks for**, also for saved places. That is less than a location, and it is not nothing.

## Where a pack comes from

1. Fetched, if its version is higher than that of the one built in. It must still have the checksum it was stored under.
2. Built in, `assets/cities/<city>.pack`. It is measured against the catalogue like any other.
3. An older fetched one, if the built-in one is broken or left out.
4. None of them: the river.

A fetched pack that does not open is thrown away and not fetched again for a day. The same goes for one that opens and turns out to be
broken when a part of it is read (`Cities.refuse`): the next one in this list takes its place on the screen, in the end the river. A built-in
one is then left alone until the app starts again. Two refusals are not held against a pack: `Big`, for memory may be there another time, and
`Closed`.

## Checks

The SHA-256 and size of the whole file come first, then the first 32 bytes, then the table with every number in it, and only then is
room made. Each part has a checksum of its own, checked when it is read, so a broken late part (snow, storm) spoils only itself.
A pack that needs a later format, engine or an unknown part marked `must` is refused; unknown fields and other unknown parts are passed over.

All JSON, the table of a pack as well as a catalogue, must be written exactly as RFC 8259 says: words in double quotes, no comments, nothing
behind the end. `PlainJson` walks through it before the phone's own parser sees it, because that one takes much more and calls itself for
every bracket, and in single quotes or comments a bracket can hide from whoever only counts.

Limits: file 4 MB, table 96 KB packed and 1 MB open, brackets 16 deep, 64 parts, 400 sheets, side 4096, 96 million dots, text 2 MB, 64 moods. Before a
part is read, the app reckons how much memory that needs at its worst moment, and refuses with `Big` if it is more than half of what it may
still take. A picture's own size is read from its first lines before a decoder sees it.

Every refusal is a `PackRefused` with one of: `Short Magic Head Version Length Big Engine Licence Table Newer Missing Damaged Closed`.

## Fetching

Written and tested against a server on the test machine, and **switched off** as long as `CityHost.ADDRESS` is empty.

- **When:** a place is shown or added. The shown one comes first, then the saved ones, one file at a time, through `WeatherHttpClient` with
  a slot of its own, so that weather never waits for a scene. HTTPS only, no redirects.
- **Resuming:** what came stays in a `.part` file, and the next request asks for the rest with `Range`. Three tries, then a minute of rest. A host
  without `Range` sends the file anew.
- **Finishing:** size and SHA-256, then `fsync`, then the new name. A half file never has the name of a pack.
- **Networks that cost money:** at most 5 MB in 30 days, about five cities, counted by what really came. Clearing data does not give it back.
- **A file that is gone or too short at the end** is `Interrupted`, not `Damaged`: only all of a pack with another checksum counts against it.
- **A full phone:** nothing is fetched unless 50 MB stay free. If the disk fills up meanwhile, the beginning is deleted.
- **The catalogue:** asked for at most every 6 hours, with its `ETag`. If the answer is not a whole, sound catalogue, the one before stays.
  Nothing signs it: the app trusts whoever holds the address, and still measures every pack.

## Keeping

At most 12 MB in the app's own files, `files/cities`. If room is needed, the longest unused goes first: replaced versions, then cities of
no saved place, then those of saved places. The last ones go only for the city on the screen, not for one that was merely added. The city on
the screen never goes. "Clear downloaded data" first breaks off what is being fetched, then empties the store; built-in packs
stay. Fetching begins again when a place is next shown, refreshed or added.

## On the screen

`LivingPlace` shows the river at once. When the city's pack is there, its first picture comes in over the river, under it the window changes to the
city, and when the city prints the picture goes. So there is never more than one scene on the graphics chip. When a scene leaves the
screen, it is closed: the pack lets go of its bytes and a reading that is under way stops at its next rows.

The picture that comes in lies in the same box as the scene under it (`SheetBox`): a wide window shows the whole sheet in its middle, a tall one is filled.

What goes wrong on the way ends in the river or in a still picture, never in a crash:

| what | then |
| --- | --- |
| the engine or the first picture finds a broken part (`PackRefused`) | the pack is closed and refused, a fetched one for a day, a built-in one until the app starts again; the next best one, or the river |
| the press finds one later | the same; until the change is there, a finished picture |
| too little memory (`Big`), or the storage cannot be read, at the start | the river, and another try when the place is next shown or a pack comes |
| the same later, under the press | the finished picture of the city |
| the chip cannot print (`ChipRefused`) | the finished picture of the city |

The river now goes through the same door: `RiverSource` is a `SceneSource`, `LivePress` a `ScenePress`. It has its own files and its own
press as before; `river.pack` waits for the shared engine, as the cities do.

**For whoever brings the engine:** implement `SceneEngine` and put it into `SceneEngine.here`. It is called on a worker and gets a `CityPack`:
`text("numbers")`, `sheets(ids) { ... }` one block after the other, `pictures(id)`, `first()`, `moods()`. It must close it with the scene. Things to know:

- Let `PackRefused` come out of whatever call it happens in: the app catches it in `PackScene`. What goes wrong on the press's worker must
  come out of the next `work()`. But a broken part that is `late` (snow, storm) must not come out: go on without that sheet.
- Read the pack's numbers with `PlainJson`, not with the phone's parser alone.
- Put each sheet on the chip and forget it. All planes of New York together are 189 MB. Each plane's plan tells the `box` that holds anything
  at all: room on the chip is needed for no more than that.
- `moods()` are the colours of 25 hours and weathers, 12 x 26 blots each, to be laid over the first picture so that it is not always a sunny
  noon. The app reads and checks them, but **nothing lays them over yet**: that belongs to the city's `still`.
- Reading needs memory of its own, reckoned from the tables: at most 63 MB for a part that Atlanta cannot do without (its people), 66 for one of
  New York's; for late parts up to 106 MB (New York's winter). A phone that gives the app 256 MB has room for the first, and may refuse the last:
  then New York has no snow on the ground.
- Reading is one thread after the other today. On this busy computer (Java, no phone) all parts of a city took 5 to 12 s, some of them read twice. The first
  opening therefore needs the first picture and a worker, and later openings a cache of the unpacked planes. **There is no such cache yet**,
  because its form depends on what the engine wants.
- The part `told` holds small programs. The app never runs them; the engine must have them as numbers.
- The words in `Cities.txt` (licences) must be shown to people once cities are.

## The hand of the press, and how it is proved

`city/press/PressHand.kt` prints a city with OpenGL ES 3 (`PressPrograms.kt`, the kit's shaders). It is a `ScenePress`; the mind says what, `PlaneShelf`
gives the wood, `AssetStock` the grain, clouds and hairs, which are the same for all cities. **It is not in `SceneEngine.here` yet**, and those five
pictures (235,158 bytes) and Boston's pack lie in the *debug* assets, `press/`: whoever puts a city on a page moves the pictures to `main`.

No phone and no emulator is needed to see whether it prints right. The app's own press runs in a JVM test on a chip of paper (`PaperChip`), which counts
textures, refuses what a chip would print wrong, and writes every call down; Chromium then does the same calls with WebGL 2, which is OpenGL ES 3.0:

```sh
node scripts/cities/proof.js begin <folder> <prints of the web press>
PRESS_PROOF=<folder> bash ./gradlew :app:testDebugUnitTest --tests '*PressProofTest.boston*' --rerun
node scripts/cities/proof.js end <folder> <prints of the web press> <where to put the app's prints>
```

This proves formulas, layout, planes, camera and light. It does not prove a phone's chip, its compiler or its speed: for that there is
`CityPressDeviceTest` in the press lane, which prints six moments of Boston on the emulator and logs the times.

## A new or changed city

```sh
python3 scripts/cities/bundle.py <folder of the kit with the packs and index.json>
node scripts/cities/golden.js <folder of the kit with unpack.js> > app/src/test/resources/cities-golden.txt
```

The first checks the packs, copies them and writes the catalogue; a changed pack needs a higher version. A new city needs its circle by hand.
The second notes what the kit's own reader finds in them, and `CityPackTest` compares the app's reader with that.
Limits: 1.0 MB a city, 5 MB together. The [size gate](app-size.md) holds them.

## From built in to hosted

1. `python3 scripts/cities/bundle.py <kit folder> --host <empty folder>` writes the files as a host needs them: `<city>.<version>.<first 12 of SHA-256>.pack`
   and `catalogue.json`.
2. Put them on any host of plain files. The packs never change: `Cache-Control: public, max-age=31536000, immutable`. The catalogue: a few minutes, with an
   `ETag`. No `Content-Encoding`, no redirects; `Range` should work, but need not.
3. Set `CityHost.ADDRESS`, and leave the packs out of the build, but not the catalogue: `androidResources { ignoreAssetsPattern = "!*.pack" }` in
   `app/build.gradle.kts`. The files stay in the repository, for the tests. One test, `thisVersionAsksNobodyForAnything`, says that there is no
   address; it changes with the decision.

## What was tested, and what was not

Tested on a computer, with `CityPackTest`, `CityStoreTest`, `CityFetcherTest`, `CitiesTest`, `CitySceneTest` and `SceneChangeTest`: all planes and words of all five packs
are those the kit's reader finds, part by part by SHA-256; broken, cut, foreign, newer and hostile files; interrupted, resumed, cancelled, cleared, wrong and
endless downloads; packs that break only when they are read; a full disk; two and fifty asking at once; what is thrown out; the order of the change on the screen.

`LivingPlaceDeviceTest` looks at a city coming in in a wide window, in the press lane. **It compiles, but has not run yet.**

Not shown by anything: time, memory and heat on a phone, that Android's own HTTP client answers `Range` as Java's does, how the fade looks,
and that `isActiveNetworkMetered` says the right thing on every phone.
