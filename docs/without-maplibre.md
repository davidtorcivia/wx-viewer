# What it takes to live without MapLibre

A study, nothing of it is built. State of 24 December 2026: the plain radar as in this branch, the painted map as in the
commit `ba8e3b2` of the branch `local/map-paint`, which goes on changing, so its line numbers are only a start.

## What there is to win

MapLibre is `libmaplibre.so`, 11.35 MB on an arm64 phone and 3.60 MB of the download, and about 0.4 MB of code that only it
needs (its own classes, OkHttp, Okio, Gson). Its letters for the painted map (`assets/land/glyphs`, 0.8 MB unpacked) could go
too, for Android can draw the font itself. Without all this the app would be at about 4 MB on the phone and 2 MB in the
download, before our own map is added. That is an estimate from the sizes of the parts, not a build.

The library cannot be made smaller by us as it is: it is already stripped. 2.24 MB of it are the names of functions it shows to
others and nobody here calls; packed they are only 0.26 MB. Building it ourselves without them, and with fewer unwinding tables,
would save perhaps 2.5 to 3.5 MB on the phone and little in the download. That is a second best if the way below is too long.

## Every use today

All paths under `app/src/main/java/zone/disinfo/wx/`.

### The three screens

| screen | where | what |
| --- | --- | --- |
| Radar page | `ui/RadarScreen.kt:404` | land, all weather layers, numbers, warnings, wind; zoom 3 to 13 |
| Small radar on the weather page | `ui/RadarScreen.kt:426`, called in `ui/WebWeatherScreen.kt:485` | the same code, one finger scrolls the page |
| Painted map (other branch) | `map/screen/PaintedMapHost.kt:190` | MapLibre draws only the ink of the land, on our glass |

A fourth, without a screen: the saved picture of the last map, drawn by `MapSnapshotter`.

### In the plain radar

| what MapLibre does | file and line |
| --- | --- |
| starts, and lives with the page | `ui/RadarScreen.kt:1436`-`1438`, `1447`-`1530` |
| the whole land, by the styles "positron" and "dark" of OpenFreeMap | `ui/RadarScreen.kt:1570`, `1800`, `1843` |
| weather as picture tiles: source, zoom, bounds, opacity, order | `ui/RadarScreen.kt:149`, `164`, `1992`-`2011`, `2093`, `2372`-`2380` |
| when tiles are read and drawn, so that no frame flickers | `ui/RadarScreen.kt:1668`-`1698`, `2075`-`2115`; `ui/RadarTileReadiness.kt:7` |
| the forecast as one picture laid on the ground | `ui/RadarScreen.kt:2178`-`2194` |
| warnings: areas, lines, and which one a finger hit | `ui/RadarScreen.kt:2459`-`2475`, `2491`-`2495` |
| numbers at towns: finds the towns, places the labels | `ui/RadarScreen.kt:2618`-`2646`, `2733`-`2785`; `ui/RadarLayerOrder.kt:3` |
| the dot of a tapped spot | `ui/RadarScreen.kt:1885`-`1910` |
| fingers, zoom limits, moving home, rest and motion | `ui/RadarScreen.kt:1622`-`1656`, `1717`-`1745`, `1878`-`1882` |
| from the screen to the ground and back | `ui/RadarScreen.kt:1641`, `2127`, `2253`, `2400`, `2490`, `2650`, `2715`; `ui/RadarWindParticles.kt:127` |
| credits of the sources | `ui/RadarScreen.kt:158`, `1708`-`1716`, `1870` |
| gives memory back | `ui/RadarScreen.kt:1777` |
| the saved picture | `ui/RadarScreen.kt:2237`-`2365`; `ui/RadarSnapshotRenderer.kt:15`-`104` |
| keeps tiles on the phone, 32 MB, and forgets them on request | `ui/RadarOfflineCache.kt:166`-`175`; `data/RadarMapCacheMaintenance.kt:14` |
| its licence is named | `ui/SettingsScreen.kt:272`, `assets/licenses/MapLibre-BSD.txt` |

Tests on the device that speak to MapLibre directly: `RadarControlsTest`, `RadarLayerOrderTest`, `RadarNowcastIntegrationTest`,
`RadarNumberOcclusionTest`, `RadarOfflineIntegrationTest`, `RadarOfflineSeedFixtures`, `RadarRasterContinuityTest`,
`RadarTileReadinessTest` (`app/src/androidTest/java/zone/disinfo/wx/ui/`). They would have to be written anew against our
map, and hold at least as much.

### In the painted map

| what MapLibre does | file and line |
| --- | --- |
| draws the ink of 58 layers of `assets/land/style.json` | `map/screen/PaintedMapHost.kt:190`, `252` |
| on a glass that we lend it | `map/paint/PaintStage.kt:98`-`200`, `276` |
| tells the camera | `map/paint/PaintStage.kt:98`-`112`, `121`; `map/screen/PaintedMapHost.kt:199`, `301`, `419`, `427`, `436` |
| fingers, zoom limits, moving home, tap | `map/screen/PaintedMapHost.kt:205`-`240`, `526` |
| warnings, spots, places kept free of names | `map/screen/PaintedMapHost.kt:263` |
| says which names it has placed | `map/screen/PaintedMapHost.kt:449`; `map/words/MapNames.kt:20`-`24` |
| lives with the page, says when it fails or rests | `map/screen/PaintedMapHost.kt:203`-`204`, `551`-`593` |

## What our own map already has

- A camera with the same mathematics, turning included: `map/words/Glass.kt` (`Camera`, `World`), `map/paint/PaintCamera.kt`.
- The rain on the ground at every zoom, its motion, its time, the scans' cache: `map/paint`, `map/screen/MapRain.kt`.
- One picture of paint and ink, printed by our own chip code. The ink arrives as one picture of the window
  (`assets/paint/print.frag`), and the print does not care who drew it. This is the seam where MapLibre can be taken out.
- The look of the land, fixed: one style of 58 layers, not two styles of somebody else.
- Times and lines that stand clear of each other and of names, and the size of a name from its font: `map/words`.
- Warnings: reading them, and which one lies under a finger, without MapLibre: `map/screen/MapWarnings.kt`.
- A clock, a time scale, a page with its credits.

## What is missing

Lines of code are estimates, from what comparable parts in this app have. Tests come on top, about as much again.

| piece | what it must do | lines |
| --- | --- | ---: |
| Tiles | Ask for the tile list (the address changes with every release of the data), load 4 to 9 tiles for a window, a few at a time, drop what is out of sight, keep the parent tile until the child is there, try again | 400 |
| Tiles on the phone | Keep them within 32 MB, throw out the oldest, obey the server's dates, serve them without a network, clear on request. `DisplayCache` has the parts, but 64 MB are for everything there | 200 |
| Decoding | Read the packed vector tiles: layers, features, tags, areas with holes, only the layers we draw | 250 |
| Areas, streets, rivers | Our 58 layers as fixed rules by zoom and class; casings under streets, tunnels, railway ties, shore lines, patterns; clip at the tile's edge without a seam | 700 |
| Names | Point names by rank, no two on each other, the same choice while the map moves, in Latin letters; names along streets and rivers, turned and bent; places kept free for our words | 800 |
| Fingers | One finger moves and throws, two zoom about their middle, turn and move, double tap, one-finger zoom after a tap, two-finger tap; keyboard and TalkBack; the small radar leaves one finger to the page | 450 |
| Weather layers of the plain radar | Satellite, temperature, dew point, wind, gusts, cloud, rain and snow sums: picture tiles of 256 and 512, one frame handed over to the next without a gap, eight frames kept | 700 |
| Numbers, wind, scale bar, tapped spot | Take `Camera` instead of MapLibre's projection; towns come from our own tiles | 300 |
| Saved picture, credits, licences | Print once into a picture; name OpenStreetMap, OpenMapTiles and OpenFreeMap on the page, as they ask | 150 |

Together about 4,000 lines and as many of tests. The whole painted map has 6,200 lines without tests. In turn a good
part of the 1,250 lines of `NativeRadarController` goes away.

How much there is to draw was counted on 162 tiles of OpenFreeMap that lay on this machine (busy places, chosen for looks, so
not an average of the country):

| zoom | tile, packed | features | points, average | points, most |
| ---: | ---: | ---: | ---: | ---: |
| 5 | 160 KB | 555 | 28,600 | 54,300 |
| 7 | 114 KB | 379 | 38,600 | 80,600 |
| 9 | 82 KB | 585 | 29,300 | 91,300 |
| 11 | 46 KB | 440 | 15,400 | 22,900 |
| 13 | 53 KB | 783 | 21,200 | 37,500 |
| 14 | 152 KB | 4,307 | 38,600 | 80,500 |

With a rim around it a window has 4 to 9 tiles, so 100,000 to 300,000 points. A good part is never drawn by our style: parks, house numbers, most kinds
of land use. That is enough work to belong on a thread of its own and into a picture that is kept, and not so much that it needs
a chip program of its own from the start.

### Two ways to draw the ink

1. **Android's own pen** (`Canvas`, `Path`, the font as it is) draws the window and a rim around it into a picture when the map
   rests or has moved far; between that, the last picture is moved, turned and stretched. Least code, best letters, no
   triangles to cut. While fingers zoom, streets grow and soften until the new picture is there, and names grow with them.
   Our print already moves paint and ink together, so nothing comes apart.
2. **Our own chip code** cuts areas and streets into triangles once for a tile and draws each picture anew. Always sharp, as
   MapLibre is, but about 1,000 lines more, and letters need a picture of their own.

Way 1 first. Whether it is quick enough decides everything and can only be seen on a phone: a full picture should take less
than 150 ms on a middling phone, off the main thread. Nothing here has measured that.

## Risks

- **It must look and move as well as today.** MapLibre is many years of other people's work on names, seams at tile edges and
  fingers. Names that jump and streets that go soft while zooming are what people would notice first.
- **The plain radar holds most of the work.** Its layers, not the painted map, keep half of the uses above. Either they are
  painted too, or they need their own picture tiles. As long as one of the three screens needs MapLibre, not one byte is saved.
- **Two engines at once.** Until the last screen has moved, the app holds both and grows.
- **The painted map itself has not run on a phone yet.** Its hardest part, lending MapLibre a glass, would no longer be needed.
- **Old chips.** Where the painting is refused, today's radar is the way out. Without MapLibre, way 1 must also work without
  our chip code: a still picture by Android's pen.
- **The data are another's.** OpenFreeMap can change its layers; a decoder of our own breaks silently where MapLibre would
  only look odd. A test with saved tiles, and a check of the layer names at run time, belong to it.

## Order

Each step can stand alone and be stopped after.

1. Measure on two phones: way 1 with four saved tiles, no network, one still picture. A few hundred lines, thrown away
   afterwards. If it is too slow, choose way 2 or stay with MapLibre and build a smaller library.
2. Tiles, their keeping, decoding. Tested on the JVM with saved tiles, no screen touched.
3. The painted map's land by our pen, beside MapLibre and behind a switch, until pictures of both lie side by side and nobody
   prefers the old one. Areas and streets first, then names, then names along lines.
4. Our own fingers, then the painted map without MapLibre. The lent glass and its second best go away.
5. The small radar on the weather page as a small painted map. Today it shows the layer that was chosen on
   the radar page, so until step 6 it could show the rain only. The owner must agree to that.
6. The other weather layers on our map, with numbers, wind and the saved picture. The device tests are carried over here.
7. Take the dependency out, with OkHttp, Gson, the glyphs and the MapLibre licence. Only now the app
   shrinks. Then lower the limits in `scripts/ci/check-app-size.py` to 4 and 6 MB.

A shorter way to the same size is to ask whether the plain radar must stay at all once the painted map is good. If its other
layers may go or wait, step 6 falls away, and with it the largest single risk.
