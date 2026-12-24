# The painted map

Rain, snow and ice as wet paint on paper, on a real map, at every zoom. The paint is in `map/paint` with its shaders in
`assets/paint`, the words are in `map/words` ([rain-words.md](rain-words.md)), the land is `assets/land/style.json` with
`map/land`, and `map/screen` joins them into the page.

## The page

The map is the whole screen. Land and paint run on behind the status bar, behind the gesture bar and behind every word;
nothing fades to paper anywhere. The page is always light paper, also in the dark theme. On the map lie:

- top right a sign for search and one for Settings, each with 48 dp for the finger;
- at the foot, 76 dp above the system's bar, 81 in the largest type, Play or Pause, one hairline of time with the shown time over its knob,
  and under it the four page words where every other page has them;
- a small ©, and a sign that leads back to the place once its ring has left the glass;
- one short line above the scale, only while something is wrong.

`MapFrame` holds all these places, sizes and rooms for the finger, for every glass and every size of type. Whoever asks for
larger type gets at least 1.3 times the usual on every glass, also sideways and on a small phone, and up to 1.6 where there is
room; the page words follow the same rule (`MapFrame.grown`). Where the line that says what is wrong does not fit, it is
broken in two. What this takes from the map, the arrival times give back: words, signs and times cover at most a fifth of a
phone held upright. On half a split phone, with large type, that line and a touched warning, it can be a third, and then no
arrival time stands there.

**The halo.** Each word and sign carries its own rim of paper, 1.7 dp thick and then running out to 3.5 (`Halo`). It is drawn
with the letters, so it cannot come apart from them. The names of the land have a fainter one: their rim is pure yellow in the
style, a colour no ink comes near, and where `print.frag` finds it, it lifts the paint two thirds of the way to paper. The
brush leaves bare only the ring of the place. Behind the status bar the land is printed at a third of its strength, the paint
in full, so that the phone's clock can be read (`u_bar`).

There is no sentence about the rain on the map. The same sentence is told to TalkBack (`map_spoken`, by `HeadlineTeller`),
in a text that holds no minute and no age, so that it is said again only when the weather is another. A touched spot is told
once, from a node of its own (`map_reading`), and nothing is said when it goes.

- **Switch:** Settings, Radar, "Painted map" (`AppSettings.paintedMap`). Until somebody chooses, it is on in debug builds
  and off in all others (`paintedMapWanted`). A phone that cannot paint gets the plain radar without asking. Settings says
  so; the switch, or the next start of the app, tries again.
- **Time:** the scale runs from two hours before now to an hour after it; the forecast ends an hour after the last scan
  (`MapSpan`). `MapClock` is live, playing or held.
  Live creeps on with the motion, at most four times a second and only as often as the picture changes. When the last
  scan is ten minutes old the map goes back to it within a second or two, TalkBack says of when it is, and all arrival times fade. With reduced
  motion it stands at the newest scan, playing goes in steps of five minutes, and a new scan is simply there. The line is
  drawn through where scans are loaded, faint where they are not, and dotted for the forecast; now has a tall mark. A tap on
  now leads back to live.
- **Only when something is wrong** (`MapSayings`): over the knob stands the true time of the scan, with its age from ten
  minutes on ("8:14 AM, 17 min old"); while the knob is elsewhere the line above the scale says it ("Newest radar 8:14 AM,
  17 min old"). That line tells, the gravest first: offline and from when the saved radar is ("no radar saved here" only
  while there is no picture at all), an old radar, the server out of reach (also when a refresh fails while pictures stand:
  the second in a row, or the first once the scan is old), no land, no radar here (most of the glass unseen by any radar), no movement known and
  so no forecast, old warnings, possible sleet. It is gone when all is well.
- **Playing** is slower the nearer the map is, or the rain would boil: 800 seconds of weather a second from afar, 340 at a
  city, 111 at zoom 12, 48 among streets (`PaintPlan.rate`). One run takes at most 24 seconds, so close by it shows a
  stretch around now, a third of it before and the rest after, or begins at the minute a finger has chosen.
- **No forecast without motion:** while the server has not worked out the motion of the newest scan (or never does), the
  scale ends at that scan and a line says why. Motion that is missing for a scan of the last 15 minutes is asked for again
  each minute.
- **A tap on the map** puts a small reading at that very spot (`SpotReading`): what falls there at the minute shown, and a
  warning's name with the time until which it holds. It goes with the next tap or after 8
  seconds, later for those who ask their phone for more time. Arrival times give way to it.
- **Behind ©** are the sources, what the colours mean, all layers of the plain radar, the speed, the places and the phone's
  location. When a map opens, the whole credit for the land stands there for 6 seconds, in two lines on a narrow
  phone, and no name or time lies under it. Back from the plain radar leads to
  the painted map. Links from Plumes open the plain radar as before.

`MapRain` asks for one scan every six minutes (every twelve with Data Saver or little memory, then without near radars),
the newest first, for the ground in sight and some more around it, once a minute and not in the background. The near radars
come for a smaller box, the view and a quarter of a degree, so that from the city inwards every one of their cells of 250 m
is used. A hole of more
than 25 minutes ends the row: nothing is made up over it. The scans go through the same cache as those of the plain radar
([radar-offline.md](radar-offline.md)); offline the page shows what is saved there and says so.

The person's own position is one place wherever it is: a new fix moves the ring, and the map only if it stood there and the
position is really another. `MapSeat` remembers the views of the last twelve places, and no coordinates for a map that was
left at home.

Warnings leave the map in the minute they run out (`MapWarnings.at`). When they are older than ten minutes or cannot be had,
the page says so. Where snow falls and the server's temperatures are near freezing, it says that some of it may be sleet or
freezing rain, for the radar cannot tell (`MapFrost`).

## The land

One MapLibre style for the vector tiles of OpenFreeMap. All of it is ink: there is no background, and white means that the
paint shows. When map and paint are two stacked views, `LandStyle.onPaper` turns that white into paper. Our own sources in
the style are `warnings`, `spots` and `rooms`. `rooms` are unseen marks under the words and signs of the page
and under a reading, placed before all others, so that no name of the land comes to stand there.

A road begins, at the zoom where the tiles first hold it, as the thin line it was from afar, and opens into a pair: the paper
between grows from nothing. The ink of all roads together changes by at most 20 percent in a tenth of a zoom (83 before).

The letters are Old Standard (SIL OFL), as signed distance pictures for the ranges we have. MapLibre draws no name of a
tile while one range is missing, so Gradle's `blankGlyphs` adds an empty file for each of the others. Names are written in
Latin letters where the tiles have them. `LandStyleTest` holds every layer, property, filter and expression against what
MapLibre Native 11.8 knows.

**The ring of the place stands on no name.** Its room (`ring-room`) is taken before any name is set. Names within reach of it are
in layers of their own (`name-city-near` and so on, chosen by their distance from the ring); there a name on which the ring
would stand is set below or above its point, or on the other side of its dot. All other names stay where they always were.
`LandStyle.round` tells the style where the ring is.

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
   glaze, so black stays black.

| Reads of a texture | for one dot of paint | for one cell of the net |
| --- | --- | --- |
| Study (`wet_k`) | about 80 to 100 | - |
| Brush | 6, and 2 more while the ring of the place is in sight | - |
| Field | - | 2 scans of 16 (close) or 4 (afar), and 14 of the motion |
| Lay | - | 65 |
| Print | 2 for a dot of the window | - |

A cell of the net stands for 16 to 64 dots of paint, so the net adds 2 to 7 reads a dot. Textures, for 412 x 892 dp: paint
6.6 MB, net about 8 MB, paper 1.8 MB, scans at most 34 MB (`PaintPress.SHEETS`). The map's own two or three pictures of the
window come on top, as with every `TextureView`.

## The paint belongs to the place

All noise is counted in units of the ground: 1 unit is 1 dp at the last whole zoom. Two sizes are mixed by the zoom, so at
a whole zoom the finer one has quietly become the coarser one. The sheet of noise is 256 dots wide; which part of it is read
changes from place to place (`part` and `hills` in `lay.frag`), so that no pattern comes back to the eye. Large numbers stay in doubles on the processor
(`PaintPlan`); the chip only gets distances from the corner of the net, and places in the paper after whole rounds of 32768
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
- What is only told looks told: a drier brush, broken strokes, no rims, more so with every minute from 4 to 30.
- A new scan flows in within 1.1 seconds, on the net, in levels, and only if it says something new of the minute shown. If
  another comes meanwhile it waits.
- **Three kinds of ground:** seen and dry is bare, unseen by any radar is ruled, and not fetched yet is plain paper
  (`PaintScan.nation` says how far the server's picture reaches).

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

While a finger throws the map, lines and times fade and come back a quarter of a second after it slows down (`Haste`): they
are drawn by the screen and would swim on their paper by one picture.

At most sixty pictures a second are shown, also where the glass could do more. While the weather runs, the next two scans are
brought to the chip ahead, a piece for each picture.

When something is missing:

1. No picture of the map arrives on our glass within 4 seconds in front: the map gets a glass of its own again and shows
   itself, clear, above the paint, which follows its camera. They may be one picture apart. What counts is the picture that
   arrived, not what the phone promised (`PaintWay`).
2. Nothing arrives that way either, no OpenGL ES 3, no half floats, no external textures, or two failures:
   `PaintLoop.State.Refused`. The host then shows today's radar.
3. The chip is too slow, at rest, dragged or playing: 2, 1.5, then 1.25 dots a dp, then every second picture is the last one
   moved along.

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
- **Edges:** at zoom 5 to 14 at most 0.006 percent of the dots of steps 1, 2 and 4 lie on the wrong side of the true
  line, further away than allowed.
- **Panning** by whole dots at zoom 8 to 18 gives the same picture, to 0.08 of 255 on average.
- **Zooming** by a thousandth changes the picture by 0.9 of 255; across a whole zoom by 1.2 to 1.4.
- **Playing** at the speeds above changes the picture between two of sixty by 1.9 of 255 at zoom 8, 1.2 at 9.4, 0.5 at 12 and
  0.3 at 15 and 16. At one speed for all zooms it was 3.7 at 9.4 and 7 close by. What is left at 9.4 (1.3 beyond the
  rain's own way) is above the 0.6 that would be calm: heavy rain that crosses a city in seconds.
- **No wallpaper:** even rain over 1800 dp is like itself, moved by 60 to 900 dp, by 0.18 to 0.23 at most (0.5 to 0.99
  before, at 315 dp).
- **Colours** (OKLab x 100, light and moderate): rain and snow 5.9 to 8.8 apart, rain and ice 9.9 and more, snow and ice 5.3 to
  7.2, and only 3.5 to 3.9 for eyes without green. Flecks and ticks tell those apart.

- **Words on the map**, on twelve pictures of this storm at 412 x 725 dp, against what lies within 1 dp of their strokes (the
  worst tenth of the dots): arrival times 7.5 and more, the words of the page 14.9, its signs 8.2 and more. Names of the land in
  the darkest rain and snow: 8.6 against the darkest fifth of the dots around them; without their rim black on that red is
  about 4. Words, signs and arrival times cover at most 10.8 percent of the glass, with
  a line above the scale and a touched warning; 8.0 with type twice as large and neither.
  The pictures were put together by a script from these shaders, this style and `MapFrame`,
  not by a phone.

## Tests

`map/**` in the JVM tests: motion against a storm with a known way, loop and pace, `PaintWay`, uniforms and reads of the
shaders, clock, choice of scans and what is asked again, lines that keep off the ring of the place, warnings, seats, land.
`PaintDeviceTest` paints a storm of its own on a real chip, lays land over it, sends the page to the background and back,
and forces the second way. It runs in the press lane (`scripts/run-press-device.sh`), which must pass there.

## Limits

- **No phone has shown this yet.** Speed, heat, battery and memory are unknown, and so is whether MapLibre draws on a borrowed
  glass on every phone. The device tests compile and have not run. The steps between the threads were read from MapLibre's
  classes.
- The numbers come from one day of weather, 9 January 2024.
- Sleet and freezing rain are painted as rain or snow. Only words speak of them.
- While another view loads, its ground is paper; there is no coarser picture beneath.
- Names that step aside for the ring make room for others, and these may take the place of an arrival time.
- Where a name has stepped aside is asked of MapLibre by a dot of the glass (`MapNames`); that has only been tried in a script.
