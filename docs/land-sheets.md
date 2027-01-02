# Land sheets

A place outside the circles of the cities has a picture of its land: one of sixteen settings, each a place that lives through the day. This page says how the app finds, opens and prints them.
The code is in `sheet/`, the press in `sheet/press/`. The word on the format is `lands/gallery/sheet/FORMAT.md` of the art library.

**State on 30 December 2026.** All sixteen regional sheets (41.4 MB total: alaska, appalachia, california, florida, greatbasin, hawaii, hillcountry, lakes, maine, marsh, midwest, northwest, plains, rockies, south, southwest) remain in the repository for tests and `-Pwx.bundlePlaces=true` offline builds, and are hosted on Cloudflare R2 + Worker at `https://packs.disinfo.zone/sheets` for default builds (`SheetStore.kt` + `SheetFetcher.kt` with HTTP Range resume, SHA-256 verification, atomic replace, and LRU cache, plus `ProgramShelf` shader binary caching in `sheet-programs`). They have the same page as a city
(`ui/city`), as long as the painted pages are switched on, which they are from the start in debug builds only ([the switch](painted-map.md)). **No device has shown one yet, neither phone nor emulator.**

## From a place to its picture
1. **A city goes first.** In the circle of a city nobody looks for a setting, also where the press cannot print that city yet (Atlanta, Augusta, Los Angeles, New York): there the plain page stays. `landOf` in `CityWeatherScreen.kt`.
2. **`SettingChoice`** says which setting a place has, by a table in the app. No place is sent anywhere. The host's list may give a land a box (`bounds`), but it counts only for a land whose name `SettingChoice` does not know; then it goes first.
3. **`Sheets`** looks into `assets/sheets/catalogue.json` (land, size, SHA-256; one a line). If the setting is not in it, or its file has turned out to be broken and there is no other, the place has the plain page.
   The host's list goes over the app's own. When it names another sheet of a land, **the one before it is shown until the new one is there**; then the old one goes from the phone, the page shows the new one when it is next opened, and a wallpaper changes to it at once.
   A fetched sheet takes the place of the old one only after this app has read it. One that it cannot read (from a later time, say) is left where it is for a day, and the old picture stays.
4. **`SheetSource`** opens the pack on a worker with the first question, gives finished pictures until the press prints, gives the strip of hours, from which Ten days cuts its prints, and lets go of everything when the page goes.

## From the forecast to a picture
- **`SheetHours`** makes of the same `Hours` that a city has what a sheet is told (`SheetState`). `SheetChoice` says for each whole hour which weather it is and how much falls, so words, strip and picture speak of one weather.
  Between two whole hours everything goes straight from one to the other: that is the way from picture to picture. Only sun and moon go by their own hour, the sun by the latitude.
  Sunrise and sunset come from `SunDays`, for cities and sheets alike. A day is reckoned round the sun's highest stand and not from midnight to midnight: in Fairbanks the sun of June sets at 24.8, 48 minutes past twelve.
  So nobody holds a clock of 0 to 24 against them but through `DayLight.near`. A day on which the sun does not set has `ends` false, one on which it does not rise has `seen` false.
  A storm and white ground are there or not there at a whole hour, so that the edge they come with is never left standing in the middle of the page.
- **`SheetCamera`** lays the land into any window: 412 units wide, standing on the strip of hours, between a framing for tall glasses and one for short ones.
- **`SheetScene`** answers the page: the inks of words and number, the edge of a storm and the inks behind it, what falls over a finished picture. A line of words has the ink of the side on which its middle lies; the number is parted along the edge.
- **The strip** is `StripPainter`, as for a city, but in the colours of the sheet's own light, on the ridge that the library drew for the land (`SheetSkyline`). Night is dark there also where a land has no night for its snow or fog.

## The dress of a day
On a few days a year a land is kept otherwise: a dress, `<land>-<day>.dress`, lies over its sheet and adds who comes that evening (`press/SheetRobe.kt`; chapter 12 of FORMAT.md). It has pictures and a table of its own; the sheet itself is never changed.
- **Who gives it.** `SheetSource` takes `dress`, which for the checksum of the opened sheet has a `SheetDress` (its own checksum, who hears that it was refused, and a function that gives the bytes), and `kept`: of a forecast, a function that says for any hour of its axis yes or no. It must go by the date and the clock of the place **at that hour**,
  not by today's. `SheetHours` puts the answer into `SheetState.dress`. Neither this page nor the press knows a date. Without the two nothing is other than on any day. `Sheets.source` gives both for a page or a wallpaper: the days, the list, the store and the switch are in [holidays](holidays.md).
- **When it is read.** When an hour that is kept stands on the page and a first picture of it is there; by a worker, once. It is worn from the picture on for which all of it lies on the chip: nobody comes late into it.
- **Who is there.** Its own company first; then the land's, but for those who are `gone`, and within the `quiet` hours for all who are not to `stay`. In hours that are not kept the page is that of any day.
- **What moves** is a row of drawings on whole beats, by whole-number chance: the web press shows the same one at the same moment. Where nothing else moves it asks for seven pictures a second (`Moves.Steps`).
- **Refused** is one that was made for another file of the land (by its SHA-256), a broken and a too new one, and one that is too much together with its land. The land goes on undressed, also if only one of its pictures turns out to be broken; then none of them is asked for again until the page is opened anew. Whoever gave it hears why, and a phone that was short of memory has said nothing against it (`Big`).
- A chosen weather is of no day, so it is never dressed.

## Limits
4 MB a setting, 48 MB all of them in the repository and in an app that has them built in ([app size](app-size.md)). The host's list is held to 4 MB a setting and 64 lands, not to their sum, for a phone fetches only the lands of its places.
It keeps at most 64 MB of them (`SheetStore`), fifteen of the heaviest and one more; the land on the screen never goes, also not for one that is taken from the shelf for a journey. On the chip 70 MB are aimed at and 120 MB is the most. `SheetPacksTest` counts it for every setting on a chip of paper with a window of 824 x 1784 dots: 50 to 52 MB, and 73 to 75 with the
mixed land and the three canvases that Android may keep of the window (69 with two). On the largest canvas the app asks for, 1275 x 2040, it is 80 and 81. **The aim is missed by a little**, the limit kept. Where many lights meet and there is no room, a light of a
quarter or less is read at a quarter of its dots. `SheetPressDeviceTest` is to measure it on a real chip.

## Weather for which a land has no light
Snow outside the months of its light has the light of the nearest month (`SheetLand.lights`); a storm with cuts stays in its months, for its tree hangs full of leaves. Without any light a storm is grey, and so is fog, unless the land has banks of fog as company, as California does.
What is missing is listed in `SheetPacksTest.theWeatherThatIsToldIsPrintedInEveryMonth`: no snow in California, Florida, the South and the Southwest, no storm on the plains from December to March.

## When a place gets another land
If `SettingChoice` changes its lines, as it must for a new region, a place may have another land after an update of the app. Its page then says "Loading scene" until the new sheet has come, and without a network it has no picture, **although the sheet of its former land
still lies on the phone**. To show that one meanwhile, three things are needed that are not there: somebody must remember which land a place had before the update, the land that is wanted and the one that is shown must be told apart (`Sheets.land` gives one
answer to both, and the fetcher goes by it), and a page must change from one land to another while it is open, which no device has been seen doing. Not built; the owner may say whether it is wanted.

## Ahead of the library
`CURES` in `scripts/sheets/proof.js` holds what is cured here and not yet in the library's `press.js`: the light that company takes from a front, shadows round noon, weather outside its months, stars behind a front of snow, the sky above the drawing.
The proof puts it into its copy of the web press. When the library has it, the list can go.

## What nobody tells the app
The height of a place, the tide, dust in the air. So the tide of Maine, of the marsh and of the northwest and the dust of the southwest are not shown. Snow that lies is known only while the forecast speaks of it. Lightning and drifting clouds, which the
web press has, are not built.

## Looking at one, and testing
`scripts/sheets/look.py` with `SheetLookTest` prints finished pictures and strips without a phone; `scripts/sheets/proof.js` with `SheetProofTest` holds the press against the web press in a browser (250 MB a land).
Unit tests: `sheet/` and `sheet/press/`. On a device, in the press lane: `SheetPressDeviceTest` (a sheet opens, rain moves, the hours turn, a lost chip gives the finished picture, memory) and `CityWeatherDeviceTest` (the page in the app). **They compile, but have not run yet.**
