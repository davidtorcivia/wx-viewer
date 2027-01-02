# Scene packs

A city's scene is one file, a pack: blocks, numbers, words, licences and small finished pictures. Hours and weathers are printed
from it on the phone. This page says how the app gets, checks, keeps and hands over packs. The code is in `city/` and, for the
screen, in `print/ScenePress.kt` and `print/LivingPlace.kt`.

**State on 2 January 2027.** All twenty packs remain in the repository for tests and optional bundled builds (`-Pwx.bundlePlaces=true`), while default builds (`wx.bundlePlaces=false`) package only `assets/cities/catalogue.json` and fetch `<city>.pack`, `<city>.quick`, and `<city>.looks` on demand from Cloudflare R2 + Worker at `https://packs.disinfo.zone` (`CityHost.ADDRESS`). A place whose city the press of the kit can print has a page of its
own (`ui/city`, `CityWeatherScreen`) as long as the painted pages are switched on, which they are from the start in debug builds only
([the switch](painted-map.md)). **Boston was the first such city, New York, Atlanta, Los Angeles, Augusta, Chicago, San Francisco, Seattle, Washington, New Orleans, Miami, Denver, Dallas, Philadelphia, Houston, Phoenix, Detroit, San Diego and Minneapolis follow.** One pack, the river, is drawn for an older press and has no kit numbers: the engine says so, and no place has it for its own. Places outside all city circles receive their regional land sheet ([land sheets](land-sheets.md)). The debug app also has a screen of its own for [Boston](#boston). Live Cloudflare endpoints and JVM unit tests have been verified; no real phone has shown the page yet.

## What is in a pack

The kit's `PACK.md` is the word on the format. The app reads: `first` (a small noon picture), `moods` (colours of other hours for it), in packs of the kit `looks`
instead of both (35 small pictures of hours and weathers, 204 x 312 dots of the whole sheet, nobody in them), `text`
(numbers, words), `sheets` (blocks: loads and numbers, a byte a dot), `webp` (clouds). A text named `dots/<x>` belongs to `sheets/<x>`: single
dots that are laid in after the numbers have been grown by two dots. `CityPack.sheets` does that by itself.

## The parts

| file | what it does |
| --- | --- |
| `PlaneCoder.kt` | unpacks the kit's own coding, with exactly the kit's numbers |
| `CityPack.kt` | opens a file and gives its parts, or refuses it by name |
| `press/CityDress.kt` | a holiday that is laid over a city |
| `CityCatalogue.kt` | which cities there are, where, which version, size and checksum |
| `CityStore.kt` | the fetched packs on the phone |
| `CityFetcher.kt` | brings packs and the catalogue from a host |
| `Cities.kt` | the door: place in, opened pack or nothing out. **`CityHost.ADDRESS` in it is the only place where an address is set** |

## Which city

`assets/cities/catalogue.json` lists city, name, kind, version, format, engine, size, SHA-256, and a circle: `lat`, `lon`, `km`. The kind says which
press a pack is made for: a place whose city is of the kind `kit` gets the page with the living picture, and the app knows that before it opens a pack. The phone
measures the distance from the place that is shown to the middle of each circle. The nearest circle that holds it wins; outside all
circles it is the picture of its land ([land sheets](land-sheets.md)). The circles are a first proposal (Los Angeles 80 km, Houston 70 so that Galveston keeps the sea, Phoenix 65, Atlanta, New York, Chicago, New Orleans, Miami, Dallas, Philadelphia and Minneapolis 60, Detroit and San Diego 55, San Francisco and Denver 50, Denver so that the towns in the mountains keep the Rockies, Washington 40 so that Baltimore keeps the marsh coast, Seattle 35 so that Tacoma and Everett keep the Northwest, Augusta in Georgia 40) and can be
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

**All words of the kit's engine 4 are printed.** Until 25 December 2026 a pack that used a word unknown to the app was refused by its name; there is none left. What the kit learns next belongs under engine 5, and until the
app has learned it too such a pack is refused by its engine: an unknown word in a pack of engine 4 is passed over in silence, and the city is then printed without it. `ProvingTest` reads the words one by one, `CityValuesTest` holds what the cities make of them.

A city with windows one by one may be at most 2,048 units wide and high, and its windows together no larger than its sheet: which window is nearest is drawn at two dots a unit.

`CityPack.ENGINE` is 4. A pack asks for engine 2 if it has clouds of its own (`skies`, the parts `sky.<name>`), fronts, windows one by one (`panes`), lights by names
of its own or snow on some flats only; for 3 or 4 if it uses what the kit learned for Atlanta, Los Angeles and New York: strokes of the city's own, shafts of rain, steam, stars, a land that goes with the page (`slides`), and more. New York asks for 4. Boston asks for 1, and pays nothing for the rest: a picture without clouds of the city's own and without fronts is printed by the
shorter text of the last pass, and the longer one is made only when a picture asks for it, or behind the first picture. `ProvingTest` holds the mind against the web press in a small city that has each of these things once, `proving.pack`: 18 moments with all
their numbers (`proving-values.json`), and 90 more with the city's numbers changed so that they ask what those do not (`proving-more.json.gz`), with how each ink is cut and which window is the nearest. `CityPressDeviceTest`
prints six of the moments on a chip. The pack lies with the device tests and is never part of the app.

All JSON, the table of a pack as well as a catalogue, must be written exactly as RFC 8259 says: words in double quotes, no comments, nothing
behind the end. `PlainJson` walks through it before the phone's own parser sees it, because that one takes much more and calls itself for
every bracket, and in single quotes or comments a bracket can hide from whoever only counts.

Limits: file 4 MB, table 96 KB packed and 1 MB open, brackets 16 deep, 64 parts, 400 sheets, side 4096, 96 million dots, text 2 MB, 64 moods. Before a
part is read, the app reckons how much memory that needs at its worst moment, and refuses with `Big` if it is more than half of what it may
still take. A picture's own size is read from its first lines before a decoder sees it.

Every refusal is a `PackRefused` with one of: `Short Magic Head Version Length Big Engine Licence Table Newer Missing Damaged Closed`.

## Colours by season

A city may say in its pack on which days of the year its leaves are out, turn, and have fallen (`turns`), and give any ink colours for spring, summer, autumn and winter (`year`). `SeasonColours` lays them in place of the colour the city was drawn in, softly within 20 days, for the day of
the page (`Hours.day`), so nothing turns under the finger. Without a day, or for a city that says nothing, all is as drawn; the small finished pictures always are. A colour that one of the city's lights names for such an ink was said of the city as drawn: it goes as far from there as the rule of that light carries the season. An app from before passes both words over. It is not `leaves`, by which Boston's leaves turn, fall and lie about. `SeasonTest` holds it against the
web press on five days of the year.

## Lamps that know the dusk

`lamps` in a story, and `hours` of a single lamp, are hours of the clock: on, off, on, off. They were written for the sun of the day the city was drawn on (`sunrise` and `sunset` of its numbers). On another day whatever comes on from noon to midnight moves with the sunset, and whatever goes off in the morning,
from three to noon, with the sunrise. Who gets up early, or goes to bed, goes by the clock. Where nothing is left between on and off that lamp stays dark; where the sun does not set all is as written. This holds for every pack, old ones too. One whose hours were written for another sunset than its own says which, in `lampsSet`. One that means its hours by the clock says so: `lampsFixed` in the story, `fixed` on a lamp.
`LampHoursTest` holds it against the web press.

## A dress: a holiday over a city

A dress is a small file in the same box, kind `dress`, that lies over one pack and names it by its checksum (`over`). It brings figures and inks of its own and says who of the usual company is away: in the hours of `quiet` everybody
who comes by the weather but for those in `stay`, and for the whole day whoever is `gone`. Nothing of the city changes, neither its file nor the numbers of its inks and figures, nor where the page lies. `CityDress.kt` reads it.

**The press knows no dates.** Two things are handed in, and without them nothing is ever dressed:

| what | where | says |
| --- | --- | --- |
| is this hour of the page kept? | `dressed: (Double) -> Boolean`, the last word of `Hours` and of `Hours.of` | for an hour counted from the first of the page, as everywhere: whether the local date and clock of **that** hour belong to the day. Left out: no |
| the dress | `wardrobe`, of `CityEngine` and of `SceneEngine.here` | `dress(over)` gives a `HandedDress` for this pack, or null: `read` opens the file by `CityPack.open(bytes, sha256)`. It is asked once, on a worker, when a city is opened; a dress that is fetched later comes with the next opening. its `refused(why)` tells that this very one was no good |

- At an hour that is not kept the city is what it is without a dress, to the number, and nothing of the dress is read but its words. A weather that somebody chooses belongs to the hour of the page on which it is chosen.
- No first picture waits for a dress: its blocks are read behind it, when an hour that shows them is near, and its people come in softly. They are kept in memory and never on the disk.
- The last living print of a kept hour belongs to the dress, so that nobody sees it on the day after.
- All 250 places for inks may be taken by the city. Then an ink of the dress has the place of another whose figures are never there together with its own (`Worn.shares`); `CityMind` asks at every light who is there.
- The reader refuses with the words above: another pack `Checksum`, a newer dress `Engine`, a broken one `Damaged`, and its words, sizes and checksums are all held when it is opened. If a block cannot be unpacked all the same, its somebody is nobody and the whole dress is refused then. The city goes on without it, and **nothing that is wrong with a dress is ever said of the city's pack** (`Dressing`, `DressedShelf`).

`CityDressTest` holds two small dresses, made for it alone, against the web press (`values-dress-<city>.json.gz`: all numbers of the last pass, the palette, who is there), and the undressed hours against the city without one.
`scripts/cities/kit_golden.js` takes a dress as its last word. The days and their rules, the list, the fetching, the switch and who hands both in: [holidays](holidays.md).

## Fetching

Written and tested against a server on the test machine, and **switched off** as long as `CityHost.ADDRESS` is empty.

- **When:** a place is shown or added. The shown one comes first, then the saved ones, one file at a time, through `WeatherHttpClient` with
  a slot of its own, so that weather never waits for a scene. HTTPS only, no redirects.
- **Resuming:** what came stays in a `.part` file, and the next request asks for the rest with `Range`. Three tries, then a minute of rest. A host
  without `Range` sends the file anew.
- **Finishing:** size and SHA-256, then `fsync`, then the new name. A half file never has the name of a pack.
- **Networks that cost money:** at most 5 MB in 30 days, counted by what really came. That is five packs, or one or two cities with their `.quick` and `.looks`. These never take what the pack beside them still needs. Clearing data does not give it back.
- **A file that is gone or too short at the end** is `Interrupted`, not `Damaged`: only all of a pack with another checksum counts against it.
- **A full phone:** nothing is fetched unless 50 MB stay free, neither a pack nor what lies beside it. If the disk fills up meanwhile, the beginning is deleted.
- **The catalogue:** asked for at most every 6 hours, with its `ETag`. If the answer is not a whole, sound catalogue, the one before stays.
  Nothing signs it: the app trusts whoever holds the address, and still measures every pack.

**A dress**, what a city wears on some days, comes by the same code (`CityStore` and `CityFetcher` with another ending, list and allowance), two weeks before its day: [holidays](holidays.md).

## Keeping

At most 80 MB in the app's own files, `files/cities`: twenty cities of today's weight with their `.quick` and `.looks`, which count and go with their pack. If room is needed, beginnings and what has lost its pack go first, then the longest unused: replaced
versions, then cities of no saved place, then those of saved places. The last ones go only for the city on the screen and for one that somebody takes from the shelf for a journey, not for one that was merely added. The city on
the screen never goes. "Clear downloaded data" first breaks off what is being fetched, then empties the store; built-in packs
stay. Fetching begins again when a place is next shown, refreshed or added.

## On the screen

`LivingPlace` gets a place and an engine. At the start it shows nothing until it knows whether the place has a city that can be printed: then the
city's first picture is there at once, and the river is never begun. If there is none, the river comes. Later, when another place is chosen, the next first
picture comes in softly over the old scene, under it the window changes, and when the city prints the picture goes. So there is never more than one scene on the graphics chip. When a scene leaves the
screen, it is closed: the pack lets go of its bytes and a reading that is under way stops at its next rows.

The picture that comes in lies in the same box as the scene under it (`SceneBox`). The river is a sheet: a wide window shows
all of it in its middle, a tall one is filled. A city fills whatever window it gets, at two dots a dp or fewer.

What goes wrong on the way ends in the river or in a still picture, never in a crash:

| what | then |
| --- | --- |
| the engine or the first picture finds a broken part (`PackRefused`) | the pack is closed and refused, a fetched one for a day, a built-in one until the app starts again; the next best one, or the river |
| the press finds one later | the same; until the change is there, a finished picture |
| too little memory (`Big`), or the storage cannot be read, at the start | the river, and another try when the place is next shown or a pack comes |
| the same later, under the press | the finished picture of the city |
| the chip cannot print (`ChipRefused`) | the finished picture of the city |

The river now goes through the same door: `RiverSource` is a `SceneSource`, `LivePress` a `ScenePress`. It has its own files and its own
press as before; `river.pack` is the one that the press of the kit does not take.

### The engine

`SceneEngine.here(context, page, hours)` gives `CityEngine`, and that a `CitySource` for a pack of the kind `kit`. For any other kind it says null after the pack's
table, before a single part is read.

- `hours` turns the pack's numbers into the forecast that is printed: `CityForecast(Hours, Company)`. **The press does not know an example from a forecast**;
  the two days of Boston are named in one line of the debug screen. Another forecast is another engine, and its scene comes in like another city.
- `CityPage` is what page and city tell each other. In: `measure`, which gives the window, the words, the foot and the number in dp, and `wish`, a chosen
  weather. Out: `view`, with the place of the number and the inks. Whoever changes the foot or the type gives another `measure`; the page is then laid anew.
- **An open page lies still.** Only another window, edge of the system or size of type lays it anew. `PageRoom` reckons the room for the words once, for the widest usual sentences,
  and that for the number for two digits. Longer words are printed smaller, and notices take the place of the small line. A wider number, 104 or -28, gets more room when it comes: it is hung anew, its room is
  not taken back, and the picture stays.
  `CityAim` keeps the camera where the first forecast put it, also while the city dresses, so somebody whom a new forecast brings may come to stand under a letter. Words too long even for small letters
  push the number, never the picture. The last place of each city and glass is kept in `cacheDir/city/aim`: the next opening begins with the remembered picture and lies where that lay,
  unless the camera finds a clearly better place for the people of the day. A finished picture that comes over a print lies where the print lies; where near and far land have parted (New York on low
  pages, `CitySource.isApart`) only its colours come. Lands do the same (`SheetSource.hung`): a picture of whole dots is never quite of the shape of the window, and what it reaches over the window is reckoned in.
- **The first picture** is the last living print of the present hour, if it is of the same pack, place, window and weather and under an hour old, with everybody in it. Else the
  two of the pack's 35 finished pictures whose light is nearest are mixed (`FinishedLooks`), laid where the print will lie, on any window. The press prints for the first time when all
  that the moment needs is on the chip; then the picture goes in .35 s.
- **Another weather, chosen or come,** waits on the old print until its sheets are there, at most .3 s, and then comes over it in .28 s. Whoever is later than that, and every
  figure that arrives while the hand turns the hours slowly, comes in over .15 s.
- **Rain and snow never stand** while the page is seen. Until the press prints, and where the chip refuses, thin strokes fall over the finished picture, in the box `air`
  of the pack. Then `LivePace` decides: 24 pictures a second where one takes up to 8 ms, 14 up to 32 ms, else 7 or fewer, always at the same pace. **A window that is seen
  never changes its dots** (`GlassKeeper`): for a moment a picture of the old size can stand in the new window, and then the whole page slides down and springs back. Only a chip that takes longer than 32 ms gets
  a coarser glass (down to .8 dots a dp), and only with its next window, when the app or the page was away; finer again if the picture takes less than 24 ms twice. What was learnt is kept (`ChipNotes`). A chip that nobody
  knows is tried before its first picture is shown, and gets its glass at once if it takes more than 64 ms. A coarse glass is seen in every edge, and a chip with nothing else to do runs slowly and looks worse than it is. Until 28 December the bound was 15 ms, and good phones got soft edges now and then. It is timed without waiting for it (a fence of OpenGL), only at rest, for each sort of picture on its own (sun, rain, snow, fog), again every 45 s while
  something falls, and at once when several pictures in a row come late. No window is printed with more than 2.6 million dots. All else that moves goes in seven steps a second, and a picture in which nothing moves is printed once.
- With "remove animations" everything stands, strokes too, and a swipe shows whole hours only.
- Two or three threads read the planes. A built-in city lies open beside its pack ([below](#a-city-laid-open)), so nothing is unpacked. Of a fetched one, the rest is unpacked into the cache (`cacheDir/city`) when the first print is there. Then the last print is kept.

### A city laid open
A pack is as small as it can be, and that costs time: the bits come one by one out of a coder that learns as it goes. To unpack a city took two seconds before its first living picture on the emulator, seven for Los Angeles with its clouds, and a phone
that has just got the app is slower still, for Android has not yet compiled it. So beside every built-in `<city>.pack` lies `<city>.quick` (`QuickPack.kt`): the table, the words and each block, cut to what holds anything and deflated.
Every phone undoes that in its own compiled code. The blocks are read one by one, straight out of the app file.

- It belongs to one pack, by its checksum, and is only a short cut. Whatever is missing or damaged in it is read from the pack.
- `scripts/places/add` writes it. `QuickPackTest` unpacks every pack and holds each dot against it. By hand: `PLACE_QUICK=<city>`, or `all`, before the test.
- It weighs two to three times as much as its pack ([app size](app-size.md)). A host needs only the packs: a fetched city is unpacked once and then lies in the cache.

### Its first pictures
Beside pack and `.quick` lies `<city>.looks`: finished prints of the city in the same container, made by the kit's own press (`scripts/places/looks.js`), as sharp as the page. `FinishedLooks` shows the one nearest to the hour and the weather until the
press has printed its own; the small ones inside the pack are for wherever a picture is small, and for a city that has no `.looks` or a damaged one. A city that slides on tall phones has a second set, whose names end in `~0`.
`scripts/places/add` makes them, `QuickPackTest` asks that every city has them.

**The programs of the chip** are kept between two starts (`ProgramShelf.kt`): to translate them is a good part of the first second. They belong to one chip, one driver and one text of the program; whatever does not fit is translated anew.

What else the first picture does not wait for: of the finished pictures only the two that are needed are unpacked; the grain of the wood, reckoned once for each phone, is begun when the app opens with the painted pages on, and made on all cores.

What an engine must keep to:

- Let `PackRefused` come out of whatever call it happens in: the app catches it in `PackScene`. What goes wrong on the press's worker must
  come out of the next `work()`. But a broken part that is `late` (snow, storm) must not come out: go on without that sheet.
- Read the pack's numbers with `PlainJson`, not with the phone's parser alone.
- Put each sheet on the chip and forget it. All planes of a city together are 67 to 89 MB, those of the river 94. Each plane's plan tells the `box` that holds anything
  at all: room on the chip is needed for no more than that.
- `moods()` are, in the packs of the older press, the colours of 25 hours and weathers, 12 x 26 blots each, to be laid over the first picture so that it is not always a sunny
  noon. Nothing in the app reads them now.
- Reading needs memory of its own, reckoned from the tables: at most 31 MB for a part of a city of the kit (Boston's), 57 for the river's storm. A phone that gives the app
  256 MB has room for all of them.
- Reading is one thread after the other today. On this busy computer (Java, no phone) all parts of a city took 5 to 12 s, some of them read twice. The first
  opening therefore needs the first picture and workers, and later openings the cache of the unpacked planes (`PlaneShelf`).
- The part `told` holds small programs. The app never runs them; the engine must have them as numbers.
- The words in `Cities.txt` (licences) must be shown to people once cities are.

### The strip of hours

Under the city lies a strip with the hours, 60 dp high; `StripAxis` says where an hour lies on it. `StripPainter` paints it on a worker, in pieces that fit each other and are the same every time.

- **Nothing in it comes from a table.** Every dp stands in the light the press has at its hour (`CityLight`) and in its weather. Suns hang where the days of these `Hours` have them,
  a moon only where one is told, neither behind a closed cover. Rain, snow, fog, lightning, windows by the clock, boats by clock, weather and warmth.
- **The land is the city's**: the parts `strip` and `sheets/strip` of its pack (`StripLand`; the kit's `CONTRACT.md` says how one is drawn, `PACK.md` how it is written). A band that goes round, in layers,
  with colours of noon. Leaves turn and fall by the day of the year in `Hours.day`; without one it is summer. An hour keeps its houses while the day goes on.
- **A pack without them**, or with broken ones, has sky and weather on the strip, and no water.
- After `Hours.until` the colour runs out into bare paper; `StripPainter.wide` is the width with it.

All of it takes about .6 s for two days on this computer (Java, warm, three dots a dp), three times that the first time. On a phone it was not timed.

## The hand of the press, and how it is proved

`city/press/PressHand.kt` prints a city with OpenGL ES 3 (`PressPrograms.kt`, the kit's shaders). It is a `ScenePress`; the mind says what, `PlaneShelf`
gives the wood, `AssetStock` the grain, clouds and hairs, which are the same for all cities. Those five pictures (235,158 bytes) lie once in the app's own
assets, `press/`.

The last pass has four editions of one text (`PressPrograms.frame`): plain, with windows one by one, with clouds and fronts of the city's own, with both. A chip only gets
the lines that its city needs, and the long one only prints while there is such a cloud or front; Boston has the plain one alone.

No phone and no emulator is needed to see whether it prints right. The app's own press runs in a JVM test on a chip of paper (`PaperChip`), which counts
textures, refuses what a chip would print wrong, and writes every call down; Chromium then does the same calls with WebGL 2, which is OpenGL ES 3.0:

```sh
node scripts/cities/proof.js begin <folder> <prints of the web press>
PRESS_PROOF=<folder> bash ./gradlew :app:testDebugUnitTest --tests '*PressProofTest.boston*' --rerun
node scripts/cities/proof.js end <folder> <prints of the web press> <where to put the app's prints>
```

The job `proof` of `.github/workflows/press.yml` does this with five prints of half the width, which lie in `scripts/cities/prints/` (`PRESS_WIDTH=412`), and fails over a mean of .5 or a
square of 6 of 255. **A new pack of Boston, or another formula of the press, needs new prints there**: `kit_golden.js` (below) with `h4_66,h4_75,h20,snow-21,thunder-15` and the page `sizes[0]` of `press-door.bin.gz` at one dot a unit.
They go with the numbers in `press-door.bin.gz` (`golden.js` with `values`, then `scripts/cities/press_golden.js`) and with the prints of `CityPressDeviceTest`: all are made from the same pack, now version 15, or none. The last time was for the quiet ground behind the words, which the kit draws anew for every city: these four prints and the six of the device test were made again. The prints at dusk were made once more, and `h4_75` came to them, when the
ground learned to rise softly where the ink turns: those two hold it.
The numbers stayed, but for the lightning, which now has fewer points: `scripts/cities/bolts.js` asks the web press for those alone and stops if any other number has changed. With `ground` as its last word
it does the same for the limits of the light behind the words and the number (`qb3`).

This proves formulas, layout, planes, camera and light. It does not prove a phone's chip, its compiler or its speed: for that there is
`CityPressDeviceTest` in the press lane, which prints six moments of Boston on the emulator and logs the times, and two of New York, one of Atlanta and two of Los Angeles: without words, 412 x 725 dp from the corner of the drawing. A new pack of one of those needs these prints anew
(`app/src/androidTest/assets/press/`, a quarter of the size, made with `kit_golden.js`: page `{"width":824,"height":1450,"cam":{"x0":0,"y0":0,"s":1,"w":412,"slide":0,"band":null}}`, with `slide` 1 for Atlanta and Los Angeles and .5 for the proving city; the upper 1448 rows, each 4 x 4 dots to their mean, WebP without loss).

**Chance is the same on every chip.** Grain, stars, rain and snow come from whole numbers of 32 bits (`PressPrograms.CHANCE`), no longer from the last digits
of a sine, which every chip rounds its own way. `ChanceTest` holds the numbers against those of the web press, and `CityPressDeviceTest` asks the chip for them bit
by bit. The river's shaders (`LiveShaders`) have the same chance; its web page has not, so its stars and the strokes on its water lie elsewhere than in the finished pictures.

## Boston

The pack is `app/src/main/assets/cities/door.pack` (version 15, 715,957 bytes), with its entry in the one catalogue: 40 km around 42.355, -71.07. It came into the shipped app on 25 December 2026, when
its owner had approved it; until then it lay in the debug build. It is found, measured and opened through `Cities` as every other city. `scripts/verify-preview-apk.sh` refuses a preview in which a
city is missing, is another than its catalogue tells, or is not in the catalogue, and one that carries the proving city or the prints of the device tests. No build has a catalogue of its own any more; `CitiesTest` says so.

In the debug app hold a finger on the icon and choose "Living Boston" (`CityActivity`). It shows the two days Boston was drawn with, to swipe through, and at the bottom
all thirteen weathers. Date, headline, line and number stand where the page has them, in the press's inks; the screen is a proof, not the page.

## A new or changed city

[Add a place](ADD_A_PLACE.md) says how, step by step. `scripts/places/add` holds a pack against the app and puts it in, `scripts/places/remove` takes it out. Whether the app can print it is not asked of a script but of the app:
**Every other city of the kit** is held against the web press too. `scripts/cities/kit_golden.js` asks the kit's own press for a list of moments of any pack and writes prints and numbers. The numbers of each city that asks for more than engine 1 lie in
`app/src/test/resources/values-<city>.json.gz`, and `CityValuesTest` holds the app's mind against them; a new pack of such a city needs new ones, and the test says so. For the prints:

```
PLACE_PACK=<pack> PLACE_PROOF=<folder> PLACE_NAMES=h03,h22,snow-12 PLACE_SIZE=412x892 ./gradlew :app:testDebugUnitTest --tests '*KitCitiesTest*' --rerun      # writes page.json: where this page lies
node scripts/cities/kit_golden.js <the kit> <pack> <folder>/page.json <prints> h03,h22,snow-12 [values.json.gz [dress]]
node scripts/cities/proof.js begin <folder> <prints>         # then the first line once more, and
node scripts/cities/proof.js end <folder> <prints> <where to put the app's prints>
```

New York was held so on 25 December 2026 on pages of 412 x 892, 360 x 640, 412 x 1100 and 800 x 640 dp at two dots: thirteen moments, day and night, storm with its shafts of rain, thunder, snow, fog, still and moving. Mean at most .002 of 255, the worst square .34.
Atlanta likewise, sixteen moments on 412 x 892, 360 x 640 and 412 x 1100 dp, among them the lamp that throws the light of a window on the boards: mean at most .001, the worst square .39.
Los Angeles likewise, seventeen moments on the same three pages: mean at most .001, the worst square .21. And Augusta, twelve moments on two pages: mean at most .001, the worst square 1.33. No device has printed them yet.
Chicago likewise on 26 December 2026, thirteen moments at 412 x 892 dp: mean at most .0002, the worst square .01.
For the cities of January 2027, Seattle first, only the numbers are held against the web press, moment by moment (`values-<city>.json.gz`), and the eight prints of `scripts/places/add` were looked at.

`KitCitiesTest` reads every city of the kind `kit` with the app's reader, all 48 hours and all weathers with its mind, and prints eight moments with its hand. `cities-golden.txt` is what the kit's own reader finds in the packs
(`scripts/cities/golden.js`), and `CityPackTest` compares the app's reader with that.
Limits: 1.0 MB a city, 16 MB together. The [size gate](app-size.md) holds them.

## Hosting on Cloudflare R2 + Worker (`places-host/`)

City packs, `.quick` caches, `.looks` first pictures, and regional `.sheets` files are hosted on Cloudflare R2 (`wx-places`) behind the Worker in `places-host/` at `https://packs.disinfo.zone`.

1. **Publish new or updated packs/sheets** with one command (uses Wrangler CLI; never commits secrets or account IDs):
   ```sh
   scripts/places/publish                    # sync changed cities + regions + catalogues to R2
   scripts/places/publish --city door        # publish one city (pack + quick + looks + catalogue), here Boston
   scripts/places/publish --region plains    # publish one regional sheet + catalogue
   scripts/places/publish --dress ny-fourth  # publish one dress + their list; those of a named city or region go with it
   scripts/places/publish --dry-run          # say what would be done; writes nothing
   scripts/places/publish --verify           # only read: does the host have all that its lists and the repository name?
   scripts/places/publish --deploy           # also redeploy the Cloudflare Worker
   ```
   No list goes up that names a file which is neither on the host nor uploaded in the same run ([add a place](ADD_A_PLACE.md)).
2. **Headers:** immutable binary blobs are served with `Cache-Control: public, max-age=31536000, immutable`, `Accept-Ranges: bytes`, and HTTP `206` Range support; `cities/catalogue.json` and `sheets/catalogue.json` are served with `Cache-Control: public, max-age=300, stale-while-revalidate=3600` and strong `ETag` (`304 Not Modified`).
3. **App build switch:** `CityHost.ADDRESS` defaults to `https://packs.disinfo.zone/cities` (and `SheetHost.ADDRESS` to `https://packs.disinfo.zone/sheets`), configurable via `-Pwx.placesUrl=...`. Default builds (`wx.bundlePlaces=false`) omit binary `.pack`/`.quick`/`.looks`/`.sheets`/`.dress` assets from the APK while keeping the catalogues and repository files intact for tests; pass `-Pwx.bundlePlaces=true` to embed them offline. `CityStore` also caches downloaded `.looks` first pictures and `.quick` unpacked planes so hosted cities open sharply and quickly.

## What was tested, and what was not

Tested on a computer, with `CityPackTest`, `CityStoreTest`, `CityFetcherTest`, `CitiesTest`, `CitySceneTest` and `SceneChangeTest`: all planes and words of all seven packs
are those the kit's reader finds, part by part by SHA-256; broken, cut, foreign, newer and hostile files; interrupted, resumed, cancelled, cleared, wrong and
endless downloads; packs that break only when they are read; a full disk; two and fifty asking at once; what is thrown out; the order of the change on the screen.
`CityEngineTest` spoils everything behind the table of each of the older packs and still gets a plain null, and the river stays at their places; `CitySourceTest` takes Boston from
its pack through the first picture, print, chosen weather, coarser glass and kept print to its end, on the chip of paper; `LiveLoopTest` and `HourSwipeTest` hold paces and swipe.

`LivingPlaceDeviceTest` looks at a city coming in in a wide window, `CityScreenDeviceTest` opens the Boston screen, swipes, chooses every weather and watches the rain move
and, without animations, stand; both in the press lane. **They compile, but have not run yet.**

Not shown by anything: time, memory and heat on a phone, that Android's own HTTP client answers `Range` as Java's does, how the fade looks,
and that `isActiveNetworkMetered` says the right thing on every phone.
