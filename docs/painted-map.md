# The painted map

Rain, snow and ice as wet paint on paper, on a real map, at every zoom. The paint is in `map/paint` with its shaders in
`assets/paint`, the words are in `map/words` ([rain-words.md](rain-words.md)), the land is `assets/land/style.json` with
`map/land`, and `map/screen` joins them into the page.

## The page

The map runs from edge to edge, behind the system's bars. On it stand only the headline, the names and times of the map,
and at the foot the word Play, one time scale and the mark ©. The brush leaves those places bare. The page is always light
paper, also in the dark theme.

- **Switch:** Settings, Radar, "Painted map" (`AppSettings.paintedMap`). Until somebody chooses, it is on in debug builds
  and off in all others (`paintedMapWanted`). A phone that cannot paint gets the plain radar without asking.
- **Time:** the scale runs from two hours before now to an hour after it; the forecast ends an hour after the last scan
  (`MapSpan`). `MapClock` is live, playing or held.
  Live creeps on with the motion, at most four times a second and only as often as the picture changes; with reduced motion
  or battery saver it stands still between scans. Playing takes about 13 seconds for the whole span. The line is firm
  where scans are loaded, faint where they are not, and dotted for the forecast. A tap on now leads back to live.
- **A tap on the map** moves the headline there, names a warning, and reads the temperature analysis. The headline speaks
  for that mark, for the place, or for the middle of the map when neither lies on the ground that was fetched.
- **Behind ©** are the places, search, location, Settings, the speed, the sources, and all layers of the plain radar.
  Back from the plain radar leads to the painted map. Links from Plumes open the plain radar as before.

`MapRain` asks for one scan every six minutes (every twelve with Data Saver or little memory, then without near radars),
the newest first, for the ground in sight and some more around it, once a minute and not in the background. A hole of more
than 25 minutes ends the row: nothing is made up over it. The scans go through the same cache as those of the plain radar
([radar-offline.md](radar-offline.md)); offline the page shows what is saved there and says so.

## The land

One MapLibre style for the vector tiles of OpenFreeMap. All of it is ink: there is no background, and white means that the
paint shows. When map and paint are two stacked views, `LandStyle.onPaper` turns that white into paper. Our own sources in
the style are `warnings`, `spots` and `rooms`. `rooms` are unseen marks under the headline and the foot, placed before all
others, so that no name of the land comes to stand there.

The letters are Old Standard (SIL OFL), as signed distance pictures for the ranges we have. MapLibre draws no name of a
tile while one range is missing, so Gradle's `blankGlyphs` adds an empty file for each of the others. Names are written in
Latin letters where the tiles have them. `LandStyleTest` holds every layer, property, filter and expression against what
MapLibre Native 11.8 knows.

What the tiles do not have: heights, streams below about zoom 12, small towns below about zoom 10.

## The passes

1. **Sheet** (`scan.frag`, `smaller.frag`), once for a scan. The server's crops (dBZ, snow, coverage; a near radar over the
   national picture) become one picture of levels 0 to 5, with coarser copies. One channel of the copies keeps the
   strongest, so a small cell of very heavy rain is still there from afar.
2. **Net** (`field.frag`, `lay.frag`), once for a picture. A north-up grid of 2 to 4 dp a cell, nailed to the ground, gets
   what falls at this moment, its motion, its steepness, three earlier shores of the heavy rain (only worked out again when
   the net moves), and the broad waves of the paper.
3. **Brush** (`paint.frag`) and **pen** (`mark.vert`, `mark.frag`) into a picture of at most 2 dots a dp, 16 dp larger than
   the map on each side.
4. **Print** (`print.frag`), at the window's full size: the paint with the land's ink over it. The ink darkens like a
   glaze, so black stays black. It fades where words want bare paper.

| Reads of a texture | for one dot of paint | for one cell of the net |
| --- | --- | --- |
| Study (`wet_k`) | about 80 to 100 | - |
| Brush | 6, and 2 more while words are shown | - |
| Field | - | 2 scans of 16 (close) or 4 (afar), and 14 of the motion |
| Lay | - | 39 |
| Print | 2 for a dot of the window | - |

A cell of the net stands for 16 to 64 dots of paint, so the net adds 1 to 5 reads a dot. Textures, for 412 x 892 dp: paint
6.6 MB, net about 8 MB, paper 1.8 MB, scans at most 34 MB (`PaintPress.SHEETS`). The map's own two or three pictures of the
window come on top, as with every `TextureView`.

## The paint belongs to the place

All noise is counted in units of the ground: 1 unit is 1 dp at the last whole zoom. Two sizes are mixed by the zoom, so at
a whole zoom the finer one has quietly become the coarser one. Large numbers stay in doubles on the processor
(`PaintPlan`); the chip only gets distances from the corner of the net, and places in the paper after whole rounds of 4096
units are gone.

An edge may stray from the truth by 1 km or 14 dp, whichever is less. Where the rain is so even that half a dBZ moves the
edge further than that, half a dBZ (0.1 of a level) is allowed instead.

## Between two scans

The earlier scan is carried forward, the later one back, each read where its rain comes from (three rounds along the
curved way), and the two are mixed in levels, never as two transparent pictures. The speed is the server's at each scan
and turns evenly from one to the next; the mix starts and ends flat. So neither place nor strength jerks at a scan, and at
a scan's own minute exactly that scan is shown.

- The age of the data (blue in `flow.png`) counts: a radar that sent the same old picture twice stands still.
- Where the speeds of two scans quarrel, or cannot be true, the way is shortened to nothing, which leaves a soft mix.
- After the last scan the motion goes on, first with the speed of that scan, within 20 minutes with the steady one
  (`mean=1`), for at most an hour. A forecast has no firm shore and no tide marks. After the hour nothing is painted but the
  ruling that also marks places without radar. That is not the same as dry.
- A new scan flows in within 1.1 seconds, on the net, in levels.

`PaintReader` is the same mathematics for the processor, so that words can say what is painted.

## Paint and ink in one picture

The ink of the map must lie above the paint, and the two must not come apart while a finger moves. MapLibre Native 11.8 can
draw into a clear `TextureView` (`textureMode`, `translucentTextureSurface`, a style without a background, a clear
`foregroundLoadColor`). Two stacked views would still be put together by Android at different moments. So `PaintStage`
lends MapLibre a `SurfaceTexture` of its own context (`TextureView.setSurfaceTexture`; the map's view stays unseen and only
takes fingers and TalkBack), and prints paint and ink into one `SurfaceView`.

The camera of each picture of the map is known: `OnCameraIsChanging` is called at once (`MapLibreMap`'s listeners come one
turn later), and notes the camera with `MapView.queueEvent` on the map's own thread, which runs such notes before it draws.
The picture carries the time when it was handed over (`SurfaceTexture.getTimestamp`); its camera is the last one noted
before.

When something is missing:

1. The map does not draw on our glass within 4 seconds: it shows itself, clear, above the paint, and the paint follows
   its camera. They may be one picture apart.
2. The chip is too slow: 2, 1.5, then 1.25 dots a dp, then every second picture is the last one moved along.
3. No OpenGL ES 3, no half floats, no external textures, or two failures: `PaintLoop.State.Refused`. The host then shows
   today's radar.

**Not tried on a phone.** The shaders were proven in Chromium from these very files. The steps between the threads were read
from MapLibre's classes and are tested only as mathematics. Speed on a phone is unknown. Lending the `SurfaceTexture`
must be looked at on several phones first.

## Measured

With the storm of 9 January 2024 in the server's own encoding: the south-east at 0.01 degrees every 6 minutes (16 scans), and
the whole east with snow, ice and missing radar at 0.02 degrees every 10 minutes (19 scans), as a second case from the same
day. The picture was read back from the shaders, in Chromium's software renderer.

Every scan was left out once and made from its neighbours. The error is in levels, where it rains; the others are the
overlap of the areas:

| | south-east: error | very heavy | moderate | east: error | very heavy | moderate |
| --- | --- | --- | --- | --- | --- | --- |
| the scan before, held | .362 | .358 | .800 | .319 | .240 | .573 |
| two scans blended | .261 | .413 | .852 | .228 | .198 | .643 |
| this engine | .110 | .803 | .932 | .138 | .685 | .756 |
| nowcast from the scan before | .197 | .633 | .884 | .210 | .575 | .681 |

The time left out is 12 and 20 minutes long. The motion in these data was found from pairs of scans, not by the server.

- **No jerk:** the speed of the heavy rain, as the eye sees it, changes by at most 3.0 percent (south-east) and 6.7
  percent (east) of the storm's speed within the minute around a scan, not more than elsewhere (4.5 and 8.4). At the last
  scan, where the nowcast begins: 1.8 and 3.9 percent.
- **At a scan's minute** the picture is that scan, to 0.004 of a level.
- **Edges:** at zoom 5 to 14 at most 0.003 percent of the dots of steps 1, 2 and 4 lie on the wrong side of the true
  line, further away than allowed.
- **Panning** by whole dots at zoom 8 to 18 gives the same picture, to 0.05 of 255 on average.
- **Zooming** over a whole zoom changes no more than about 0.8 of 255 beyond what any zoom step of that size does.
