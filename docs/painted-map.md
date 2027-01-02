# The painted map

Rain, snow and ice as wet paint on paper, on a real map, at every zoom. The paint is in `map/paint` with its shaders in
`assets/paint`, the words are in `map/words` ([rain-words.md](rain-words.md)), the land is `assets/land/style.json` with
`map/land`, and `map/screen` joins them into the page.

## The page

The map is the whole screen. Land and paint run on behind the status bar, behind the gesture bar and behind every word;
nothing fades to paper anywhere but under the open choice of layers. The paper is light by day, and dark where the setting Dark says so ([The night](#the-night)). On the map lie:

- top left the word for what is shown, Rain, Wind or Temperature, which opens the choice ([Layers](#layers));
- top right a sign for search and one for Settings, each with 48 dp for the finger;
- at the foot, 76 dp above the system's bar, 81 in the largest type, Play or Pause, one hairline of time with the shown time over its knob,
  and under it the four page words where every other page has them;
- a small ©, and lower left the sight that zooms to where the person is (to zoom 12, or as close as the map is already). It is always there. Where that position is not known, or older than
  five minutes, the phone is asked for it, and what comes of it stands over the sign;
- over the sight a needle that leads back to a chosen place, once its ring has left the glass; where the glass is low it stands beside it;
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

- **Always on (30 December 2026):** Painted pages are now the sole UI mode across debug, preview, and release builds (`paintedMapWanted` always returns `true`). A phone whose GPU cannot run OpenGL ES 3 falls back to plain radar automatically and offers a retry in Settings.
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
- **Playing** moves a storm by about 42 dp a second over the glass at most, at any zoom, so that it takes some ten seconds to
  cross a phone (`PaintPlan.GLASS`). What counts is the speed below which 85 percent of the rain in sight goes, heavy rain weighing more
  (`PaintReader.drift`); so a few cells may be faster (see Measured). A scan whose motion is not known borrows that of the nearest one
  that has it, and a change of the pace comes over about half a second, never at once. From afar, where that is slow enough, it plays 800
  seconds of weather in a second, 340 at most at a city (`PaintPlan.rate`).
  From afar a run goes through all scans, up to 48 seconds. Otherwise it takes about 24 seconds, but shows at least two minutes of
  weather: that is longer from about zoom 14.5 on, 40 to 55 seconds at 14.6 to 16 and nearly three minutes at 17.5.
  So close by it shows a short stretch around now, a third of it before and the rest after, or from the minute a finger
  has chosen, and begins again where that stretch began, not with the first scan. The step back is led over in .6 seconds (`PaintLoop`).
  Whoever goes nearer while it plays sees what lies around the minute on the glass.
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
the page says so. How they look is told under [Warnings](#warnings). Where snow falls and the server's temperatures are near freezing, it says that some of it may be sleet or
freezing rain, for the radar cannot tell (`MapFrost`).

## Layers

The word top left (`MapLayer`) says what lies on the paper. A tap opens the others under it, each with 48 dp for the finger, the one that is
shown underlined in red. They are written on bare paper, which runs out softly over the map to the right and below, for on paint, roads and names seven words were hard to read. A tap beside them closes the choice. Rain is the first word and what opens at first; after that the last choice is kept,
for all places alike (`MapSeat.layer`). Rain, wind and temperature are always there; cloud, snow on the ground, smoke and lightning only while the server
has them and there is something of them (see below). One layer is shown at a time. The names of the land step aside for these words, and under them the paper
is cleared closely in the shape of the letters, in the colour of what lies there (`Clearing`), so that no road runs into them and no cloud of paper stands
on a wash. While the choice is closed a small notch cut after the word says that it opens. Another layer comes over
the one before within .6 seconds. Hatching, land, scale and signs are the same for all.

All layers of the air are painted as the rain is, in watercolour on the same paper, by one brush. A layer is no more than a net of numbers for a piece of
ground (`AirHour`), a table of pigments (`AirInks`), and for some a few marks (`PaintHairs`, `PaintStrokes`). Only the clouds have a small brush of their own, for they are
finer than any net. A new layer brings a net and a table and no shader.

- **Once a cell of the net** (`airlay.frag`): the number between two hours, how steep it is, the wash its pigments make, clouds and wetness of the
  paper, drops of water, and for the wind the unrest of the paper drawn out along the air. **Once a dot** (`air.frag`): the net twice, the paper twice, and
  the hairs once where there are any. So five reads where the rain has six, and on the net at most 116 where the rain, between two scans, has some 120.
  While only the hairs drift the net is not laid again.
- What the rain and the air share stands in one text each, among them `paper.glsl` (the waves), `tooth.glsl` (the grain) and `ruling.glsl` (what is not known): a line `//+ name` in a shader asks for it. Every noise
  belongs to the ground and two sizes of it are mixed by the zoom, so nothing jumps.
- A piece of ground reaches 128 dp beyond the glass (`AirGround`) and is worked out off the main thread. It serves until less than 40 dp of it are left or the
  zoom is a third of a step away. From hour to hour the numbers themselves go over into each other, so the shores wander; only a leap in time or another
  piece of ground is laid over within .6 seconds (`AirTide`).
- Where the server's numbers end the wash runs out raggedly, here wet and there dry. Beyond is bare paper; under cloud, snow, smoke and lightning, where bare paper means that
  there is none, it is ruled with the grey lines of the rain's "not known". A touched spot there says "Not known here", and never that there is nothing.
- **Shores** (`AirInks.Shores`): snow, smoke and the storm under the lightning are coats that lie on each other, as the rain's. Each has a place on a ladder of the layer's own numbers;
  on dry paper it ends in a crisp shore with a dark foot, on wet paper it runs out. Under a warning these paints give way a little (`yields`), so that
  the red lines are read on the darkest of them.

**Wind** is a thin wash from teal into indigo, deeper the harder it blows, and in it long hairs along the true way of the air: thin at the tail, pressed at the
head, longer, broader and closer in strong wind; some are ink and some lift the wash. Below about five miles an hour there is only paper. Over a city the
paint is a quarter thinner, for there the streets come first.

- The hairs run the way the wind goes, head first: some ten dp a second in a breeze, fifty and more in a gale, and one in five, broad and dark, runs ahead as a gust does.
  Long even strokes that slide along themselves seem to stand still, so a hair is pale at its tail and dark at its head: that is what the eye follows.
- The mesh is the whole way of a hair, 16 bytes a corner, some 100,000 corners for the country and 250,000 over a city, twice that where all of it blows hard: few where the way is straight, more where it bends. It never moves; the hair is a window that `hair.vert`
  slides along it, so it follows every bend. After four seconds it has faded and begins again. A square of the ground always throws the same dice, so the
  next piece of it has the same hairs.
- While a finger moves the map the finished picture of any layer of the air goes with the land. It has a rim of 104 dp beyond the glass (`PaintPlan.ROAM`), and is painted anew only where the
  finger has gone past that, at another zoom, or at most eight times a second when there are new numbers (`PaintLoop`). The wind holds still meanwhile. While it blows its rim is 16 dp, as the rain's.
  Both hours of a minute are worked out beside the main thread, at the same time, for a piece of ground that reaches 224 dp beyond the glass; the next piece is begun when 120 are left.
- They run thirty times a second and come to rest where they are a minute after the last touch: a map left lying costs nothing. With reduced motion
  they never move.
- Numerals stand among them (`AirSpots`): first up to five for the strong winds, so that nothing
  is stronger than a number and has none near it; the first has the unit. A single number that disagrees with all around it gets none. None stands on a name, a sign or a
  road: the land itself is asked, at most 48 times when the map comes to rest. They are letters of the land (`LandStyle.numbers`, layers `number*`): MapLibre draws them with its
  roads and names, so no throw of the map can part them from it, and where a name or a sign needs the room they give way. Their rim is a paper one, as that of the names. They stay on their spot until it rests elsewhere.
- The numbers find their places beside the main thread (`NumberDesk`). Only the main thread may ask MapLibre whether a road is there, and waits for the answer: so each question is a message of
  its own, and all of it ends when a finger touches the map.
- The unit, and what stands under a number, are one text with it in smaller letters: apart, MapLibre would let the number push its own unit away.
- Then the empty parts of the glass are filled (`AirSpots.fill`): the next number always stands where it is farthest from all others, 20 in all and none nearer than 84 dp to another;
  first beside the roads, and then, where the glass is still empty, across them: over a city there is no spot without one. The temperature does the same with the degrees of that very spot.
- A touched spot says "14 mph", and below it "from the west, gusts 21" where the gusts are stronger. Under a warning its name and end stand there instead. Units are those of the settings.
- TalkBack hears the layer, the place, its wind and the hour in quarters of an hour (`map_spoken`), and Play says "Play the wind".

**Temperature** is pigments that run into each other: violet and blue in the frost, all but clear above freezing, then green gold, ochre, orange and madder. There are no
lines. Here and there a wash left a tide mark at a round number of degrees, and at freezing nearly twice as strong. From afar
that is every ten degrees, from zoom 6.75 on every five, from 8.75 on every two; in Celsius every five, two and one (`Ladder`).
A patch less than about 46 dp across has none: its numbers are filled up to the next.

- Every number says how warm it is on the ground where it stands, upright (`WarmWords`); that of the warmest spot is a little larger. Only "Freezing" is written along its line
  (`WarmLines.freezing`), where 32 is reached, on a long stretch twice. Numbers slanted along the other round degrees stood here too, and two kinds of numbers were one too many to
  read. None lies on a name, a sign or where roads meet; "Freezing" may cross a single road. They are set when the map rests, and go once its minute is five minutes from theirs. Their
  rim, and that of the word of the layer, is the paint beneath them, 62 percent of the way back to paper.
- The server tells whole degrees. Close by they are smoothed over up to 28 dp, or the shores would be staircases; a touched spot reads the server's number.
- A touched spot says "41°". TalkBack hears "Temperature", the place, its degrees and the hour.

**Cloud** is one ink with one rule: more ink is more cloud, and clear is the bare map (`sky.frag`, `cloud.frag`). Low and thin cloud is a pale neutral grey, high and cold cloud a full wash; folds of the
tops come from what is colder or warmer than all about it. The edge is the satellite's own.

- The server cuts the pictures of GOES (`/api/radar/cloud/:time/crop.png`), every ten minutes for three hours; the last two are shown. Between two of them the clouds travel by the way in `flow.png`; without one they go
  over into each other where they stand. There is no hour to come: the scale ends at the newest picture.
- All of it is cut for the ground on the glass and a quarter more on each side: the whole scale with at most 400 cells a side, and the minute that rests on the glass with up to 1000. The rim lies on round degrees, so a small move asks for nothing.
- Words lie on the land where the sky is the same all round (`SkyWords`): Clear, Mostly clear, Partly cloudy, Mostly cloudy, Overcast, by the share of cloud within ten miles.

**Snow depth** is snow that lies on the ground, a blue that deepens at 1, 4, 8, 14, 22 and 36 inches. **Smoke** is sepia near the ground, drawn out in bands, a coat at 4, 12, 35, 75, 150 and 300 µg/m³; over a city it is a veil,
or the streets would go under. Both are the model's, for now as well as later (`snowdep`, `smoke`), and so there is nothing measured in them.
It is all the snow that lies there at the minute of the scale, new and old, and not what falls in some hours. Beneath the deepest number, and in the reading of a spot, stands so: "on the ground at 5 PM".

- Up to five numbers stand on each, as on the wind; the strongest smoke has its unit beneath. A touched spot says "7 in" or "18 cm", and "Unhealthy" over "80 µg/m³".
- The words of the smoke stand in one table (`SmokeWords.steps`) with one test. They have not been compared with their source yet, and are made for the mean of a day.
- The server's sheet has one byte a number and ends at 254 µg/m³: what is more is told as "250+".
- When the map rests from zoom 5.5 on, the numbers of the shown hour are asked for again for this piece of land, twice and then four times as close (`grid.bin?w&s&e&n&step`). Only an answer with `X-Grid` is taken for that. A server that
  sends the whole sheet instead is not asked a second time.

**Lightning** is every stroke to the ground of the last two hours, a small round point at its place, none left out and none moved (`strike.vert`): yellow with a rim of ink for ten minutes, then rust that
fades. Beneath lies the storm in indigo, from the same scans and the same net as the rain. Beside old trails stands how long ago they were. A touched spot says "Strike 3 mi" and "in the last 10 min".

- The source gives strokes on squares of .01 degree, so from about zoom 8 on they stand in rows. They are not shaken to hide that.
- They come as runs of five minutes (`/api/radar/strikes`). A stroke is seen from the end of its run on; there is no hour to come.

**What is offered** (`MapOffer`): when the layer on the glass is there, the server is asked for one of these four after the other. Cloud needs a picture of the last hour and a half, lightning a stroke of the last two hours,
snow half an inch and smoke 4 µg/m³, all in sight or within 6 degrees of the place. 400 or 404 means that the server has no such thing: it is not offered, and asked for again after an hour. Another failure changes nothing and is tried after two minutes; an answer
holds for ten. With Data Saver they are asked for only when the choice is opened. A layer that is being looked at does not vanish; the last choice, of which there is none today, gives way to the rain and is kept for another day.

`MapAir` asks the server for its lists every five minutes, and only for the layer that is shown; while it is neither the rain nor the lightning, no scan is fetched. What was
measured (RTMA, every quarter of an hour, back to two hours ago) comes first and the forecast (RRFS, every hour) goes on from it, on the same scale,
drawn through until now and dotted after. Both lists are asked for at once, then the two sheets around now at once, for until they are here there is nothing to see; the others follow one by one: at most 14, 174 KB each for the wind and 74 KB for the temperature. Data Saver takes every
second of the measured ones. Gusts come only for the minute that is shown, and their lists after the first sheets. The three sheets around now stay when another layer is chosen, so that it is back at once. All goes through the app's own cache, so that what was seen is there without a
network. The server's cells are a tenth of a degree, a hundred dp over a city: there the wind is smoothed between them (a cubic spline) and small
winds, such as a sea breeze, are not in it.

## The night

By the setting Dark the same map is printed on paper dyed with indigo, and changes while it is open (`PaintedMapHost.night`). The brush lays the same paint; what differs is the print
(`printnight.frag`), the inks of the land and the words of the page.

- **The print** asks of every dot what the day's coat lets through, and lays body colour for it: rain green, over ochre into red, falling snow blue into white, ice violet, wind and cloud pale.
  Nothing shines. A dot that is darker than those about it stays so: every pool, dried edge and grain is kept, by two small blurs of the paint (`hush.frag`), of 4 and of
  some 20 dp, made after each new painting and not for each picture. The paper has its fibres and clouds nailed to the ground as by day, and is wiped darker at the head
  and at the foot, where the signs of the page stand.
- **Snow on the ground** goes in clear steps from a grey blue veil to a warm white. It is the one light ground of the night, so its numbers are black.
- **Temperature** is painted as a cipher and not as a colour (`AirInks.night`): green says how much of the wash lies there, and red, measured by it, how far up the ladder it is. The print has a colour for each
  step, violet and blue in the frost, sea green above it, then straw, gold, orange and madder. So the thirties are as painted as all else, and thick or thin, one warmth is one colour.
- **The land** is the style of the day in other inks (`LandStyle.night`), with nothing moved. Three colours in it are words to the printer: blue is water, green the rim of a name or
  whatever is bare paper by day, and purple the rim of a number on snow, which takes the lines away and leaves the paint. No ink may come near them; a test holds that. The signs are on a sheet of their own, `land/night`.
- **The page** has the colours of `Survey.Night`. Its words have no rim: the dye behind them is a little deeper, with no end that is seen (`Halo.DYE`). So have the arrival times, which are pale with a breath of
  green, blue or violet (`RainInks.Night`).

## The land

One MapLibre style for the vector tiles of OpenFreeMap. All of it is ink: there is no background, and white means that the
paint shows. When map and paint are two stacked views, `LandStyle.onPaper` turns that white, and by night the words to the printer, into paper. Our own sources in
the style are `warnings`, `spots`, `numbers`, `transit`, `bays` and `rooms`. `rooms` are unseen marks under the words and signs of the page
and under a reading, placed before all others, so that no name of the land comes to stand there.

**Names.** Great places are capitals from afar and small ones are written; states and nations stand wide and faint, below the numbers of the weather, and go where one of these needs
the room. A number keeps off every other name, off roads and off the borders of states. The Chesapeake's name runs along the bay, on a line of our own (`bays`): the tiles have only a point for it. MapLibre
measures such a name in the size it would have at zoom 18 and leaves it out where the line is shorter, so it may not grow for ever.

A road begins, at the zoom where the tiles first hold it, as the thin line it was from afar, and opens into a pair: the paper
between grows from nothing. The ink of all roads together changes by at most 20 percent in a tenth of a zoom (83 before).

**Rails and stations.** The tiles do not tell a freight line from a commuter's: all heavy rail is one thin grey line from zoom 10, with ties from 13. What people ride in a city is stronger: subways, light rail and
trams in ink, lighter where they run under the ground (`transit`, from zoom 14, for below that the tiles do not have them). From farther out they come from our own
`assets/land/transit.json`: subways and light rail (`metro`) from zoom 8.6, trams from 11.5, one solid stroke for all tracks of a line, which tells them from the roads' pairs. `scripts/map/transit.py`
gathers it from the same tiles (OpenStreetMap, by OpenFreeMap) for the cities that stand in it; run it again when a city opens a line. 243 kB, 60 packed. Stations stand as small rings from zoom 12, with their names from 13.2.

The letters are Old Standard (SIL OFL), as signed distance pictures for the ranges we have. MapLibre draws no name of a
tile while one range is missing, so Gradle's `blankGlyphs` adds an empty file for each of the others. Names are written in
Latin letters where the tiles have them. `LandStyleTest` holds every layer, property, filter and expression against what
MapLibre Native 11.8 knows.

**The ring of the place is a red dot** with a thin rim of ink, the only filled red on the map, and **stands on no name.** Its room (`ring-room`) is taken before any name is set. Names within reach of it are
in layers of their own (`name-city-near` and so on, chosen by their distance from the ring); there a name on which the ring
would stand is set below or above its point, or on the other side of its dot. All other names stay where they always were.
`LandStyle.round` tells the style where the ring is.

What the tiles do not have: heights, streams below about zoom 12, small towns below about zoom 10.

## Warnings

A forecaster's own box round a storm is a line of the pen, in the style of the land (`Warning.drawn`). What holds for whole counties or
zones and is a warning, a watch or an advisory is hatched in red (`Warning.hatched`): crossed along its border, single slanted lines
inside, never a tint, for a tint would look like weather. Statements, outlooks, air quality and tests are only told where one touches the
map, and so are the warnings for ships: they hold on the water, where nothing is hatched, and would only spill over the coast. Some of the
gravest have none of the three words in their names and are hatched as warnings: Evacuation Immediate, Civil Emergency Message, Local Area Emergency,
Extreme Fire Danger, orders to take shelter.

- **The ground** (`PaintHatch`). The server follows every island of a coast, but so coarsely that islands are triangles. So all areas are
  joined, gaps of up to 4.4 km are closed (between 10 and 84 dp, so from afar a free strip narrower than that is hatched too), the border is smoothed
  and lies .2 km further out, at least 3.5 dp, so that it reaches the shore. Smoothing alone would take away what is narrower than about 3.5 km: barrier
  beaches, small islands, small cities. These come back .8 km wider on all sides, at least 5.5 dp, and the map's own water cuts them to their shore.
  No warning is so small that nothing of it is seen. What comes of all this is a small picture of the distance to that border on a north-up grid of 5 dp, once
  for all areas and once for the warnings alone. It reaches 190 dp beyond the glass, is nailed to the ground and is worked out off the main
  thread, again only when less than 88 dp of that are left, the zoom goes to another step or the warnings change. From zoom 10 on it is always the same.
- **The lines** are drawn in `print.frag` for every dot of the window, over the rain and under the land's ink. Whatever the land has laid
  keeps itself free: water, roads and the rims of names are white that covers, so the map's own coast cuts the hatching and no
  other coast is needed. Behind the status bar it is as faint as the land.
- They are counted from the corner of the world and lie on the ground. From line to line it is 6.2 dp at a whole zoom; where they part, others come
  up between them, and at the next whole zoom these are lines like all the rest. A line is .55 dp wide inside and 1.05 at the border.
- From afar whole states may be under a warning, and the storm comes first: from zoom 7.5 down to 5 the crossed border narrows from 27 to 13 dp and the
  ink falls to .7 of its strength (`PaintLines`).
- Within a watch or an advisory a warning has a crossed border of its own, and its lines are a little stronger.
- New ones come up within .4 seconds, and those that have run out go so; another border moves over (`PaintLoop.ink`). With reduced motion it is at once.
  The next piece of the same ground takes the place of the last one unseen. Where the glass runs ahead of both, nothing is hatched until the lines come softly.
  Without a warning in sight there is no texture and no read.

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
| Field | - | 2 scans of 21 (close) or 4 (afar), and 14 of the motion |
| Lay | - | 65 |
| Print | 2 for a dot of the window, 1 more with hatching, 2 while it goes over into another | - |
| Print by night | 10, and the same for hatching; after each new painting 36 for each dot of two small sheets of together .2 MB | - |

A cell of the net stands for 16 to 64 dots of paint, so the net adds 2 to 7 reads a dot. Textures, for 412 x 892 dp: paint
6.6 MB, net about 8 MB, paper 1.8 MB, hatched ground .1 to .25 MB, scans at most 34 MB (`PaintPress.SHEETS`). The map's own two or three pictures of the
window come on top, as with every `TextureView`.

| Reads of a texture | for one dot of paint | for one cell of the net |
| --- | --- | --- |
| Wind, temperature | 5, 4 | 112, 34 |
| Snow, smoke | 4 | 38, 116 |
| Cloud | 5 | 38, and 9 for each of the 9 cells of its finer net: 119 |
| Lightning | 5, and none for the strokes | 38, and the field of the rain |

A layer of the air has a net of its own, laid once (`airlay.frag`), and one brush (`air.frag`, for cloud `cloud.frag`); the print is the same for all. For 412 x 892 dp its
textures are the paint and the paper as with the rain, a net of 1.7 MB and an hour of .4 MB; the wind has 1.9 MB more for a picture of its hairs, 1.5 dots a dp, and
1.5 to 4.5 MB of corners for the hour whose hairs are seen (`hair.vert`), and for the other only while one goes over into the other. These read no texture, but over a windy region they lie some two layers thick. Altogether, paint and paper included: wind 13 to 19 MB, temperature, snow and smoke 9 to 10, cloud 13 to 19, lightning 19 to 27, the rain with one scan 12 to 19. All of it goes when the rain comes back. How long it takes on a phone is not measured.

## Calm close by

From afar the paint may be lively; close by the eye asks where the rain ends, and grain and blooms there look like noise. So
from zoom 9.6 on, and fully from 11.4 (`PaintPlan.calm`, `u_law`), there is one clear shore with a darker tide mark, flat washes
in few steps, and weaker grain, blooms and marks of the pen. The washes themselves lie thicker (`calmCoats`), so that the step
from one to the next is always more than anything inside them. A step has a shore only where the rain really changes, by .018 to .05 of
a level a km over more than two cells of the national radar (`hill` in `field.frag`): in even rain near a step the radar's own trembling
would draw islands with dark rims, and there the step is a broad passage without a rim. Snow and ice below the first step keep a
thin even wash, for flecks and ticks fall there too, and the touched spot says "Almost dry". Red has one clear edge of its own. All
steps are without a jump. The laws, and the colours, are those
of the web page of this map: `gain` and `cool` say how thick the paint lies at each zoom, ochre begins at level 2.9 and red at
3.76, and red is as deep as there.

Two things differ from the web page on purpose. The blue of ice is a little redder than there: for eyes without green, snow and
ice are then 1.8 apart in the light wash and 3.6 in the moderate one, instead of 1.4 and 2.7 (OKLab x 100). And a forecast has
a softer shore than what the radar has seen, also close by. The grain of the paper is another picture, so the small bays of a
shore lie elsewhere.

## The paint belongs to the place

All noise is counted in units of the ground: 1 unit is 1 dp at the last whole zoom. Two sizes are mixed by the zoom, so at
a whole zoom the finer one has quietly become the coarser one. The sheet of noise is 256 dots wide; which part of it is read
changes from place to place (`part` and `hills` in `paper.glsl`), so that no pattern comes back to the eye. Large numbers stay in doubles on the processor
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

**The camera of each picture of the map is known**, in three steps:

1. *Asked of the map itself.* `MapLibreMap.getCameraPosition()` only remembers a camera. It is made anew when the app moves the
   map, when it comes to rest and after a finished picture, but not by the steps of a finger or of a throw (`Transform.moveBy`,
   `setZoom`); so in a drag it was that of the picture before, and paint, hatching and words hung behind the land by the way of
   the finger in one picture. `PaintStage.camera()` asks `getZoom()` and `Projection.fromScreenLocations()`, which go straight to
   the native map, for the middle of the glass and a spot beside it (`PaintCamera.live`). That is two calls for a step. Padding
   is in the answer. MapLibre reckons with whole dp, rounded up, and draws them over the whole view; the paint does the same.
   `OnCameraIsChanging` is told while the map glides by itself, and only `OnCameraDidChange` while a finger drags it. Whoever follows
   the map needs both (`MapLibreMap`'s own listeners come a turn later).
2. *Noted at the right moment.* While MapLibre tells of a new camera its drawing thread does not have it yet: it is handed over in the
   next turn of the main thread (`AndroidRendererFrontend`), after the rest of the screen's picture. A picture begun in that time
   is still of the old camera. So the note, which goes to the map's thread by `MapView.queueEvent` and runs there before the next
   picture, waits until that turn is over (`PaintNotes`); so no picture can be drawn between the camera and its note, on either side.
   The main thread may itself ask something of the map's thread and wait for the answer. So the note waits 4 ms at a time and then
   goes to the end of the queue: the question has its turn, but no picture, for that thread draws only when its queue is empty. The names of the
   land (`MapNames`), which are many questions, are asked for in a message of their own after the map has said that it is idle: MapLibre says
   it just before it hands a camera over, and there each question would wait behind the note.
3. *Found again by time.* The picture carries the time when it was handed over (`SurfaceTexture.getTimestamp`); its camera is
   the last one noted before (`PaintSteps`). A thousand are kept, for a slow chip takes a picture long after it was handed over.

The bare paper under the ring of the place is a spot of the ground (`PaintGap`), and each picture says where that lies.

**Words and lines** are drawn by the screen on another glass. Laid for the live camera they would run ahead of their ground, laid
for the last picture that was shown they would hang behind. `PaintFlight` measures the way from the finger to the glass and gives
the camera that will be there with them. It cannot be better than one picture now and then: Android puts the two glasses together
as each is ready. Only since Android 14 can they be tied (`SurfaceSyncGroup`), and then the land would wait for the words. In a throw of 6000 dots a second one picture is 100 dots at 60
a second and 50 at 120. That would be seen, so words and lines fade from 200 dp a second on and are gone at 700, and
come back a quarter of a second after the map slows down (`Haste`); at 200 dp a second one picture is 3.3 dp.

At most sixty pictures a second are shown, also where the glass could do more: land and paint wait together, being one picture.
Only a map that shows itself (below) is followed as often as it moves, and these pictures do not use up the turns of later ones. While the weather runs, the next two scans are
brought to the chip ahead, a piece for each picture.

When something is missing:

1. No picture of the map arrives on our glass within 4 seconds in front: the map gets a glass of its own again and shows
   itself, clear, above the paint. As soon as Android has taken one of its pictures (`onSurfaceTextureUpdated`), the paint is laid for the
   camera of that very one. They may be one picture apart, for they are two glasses.
   What counts is the picture that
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
- **Panning** by whole dots at zoom 8 to 18 gives the same picture, to 0.03 of 255 on average.
- **Zooming** by a thousandth changes the picture by 0.3 to 1.0 of 255; across a whole zoom by up to 1.3.
- **Pace:** this storm went at 20 m/s over Atlanta at 8:46. On the glass that was 69 dp a second at zoom 9.4, 87 at 10.3, 130 at
  11.8, 188 at 13.2 and 358 at 14.6, before the law of 42 dp. Between two of sixty pictures playing now changes the picture by
  1.5 of 255 at zoom 8, 0.9 at 9.4 (1.3 before), 0.6 at 10.3, 0.3 at 12 and 0.2 from 15 on.
  Counted again as a play of these scans, with the pace of `PaintReader.drift`: the fastest heavy rain over Atlanta goes 55 dp a second
  at zoom 7 to 8.4, 48 at 9.4, 45 at 10.3 and 42 to 43 nearer; elsewhere in this storm up to 58, and 56 in a made-up hurricane that turns
  over the place. From one picture to the next the pace changes by 2 percent at most.
- **Even rain** at a step, made up with the radar's half dBZ: the lightness of the wash spreads (OKLab x 100, standard deviation) by 4.1
  at zoom 9.4, where it is meant to be lively, 1.5 at 11, .8 at 12.6 and 1.0 at 14.6; before 6.5, 8.1 and 2.9 for the last three.
- **Close by**, beside the web page at the same minute and place: a flat moderate wash is the same colour to 7 of 255 at zoom 9.4 and
  10.3 and to 2 at 11.8 and nearer; before it was paler by 20 to 39 in red. The grain inside it (standard deviation) went from 2.8 to
  2.0 at 11.8, 3.0 to 1.5 at 13.2 and 2.4 to 1.0 at 14.6; the web page has 1.5, 1.3 and 1.1. At 9.4 and 10.3 the app is still grainier
  than the web page: 6.3 and 4.4 against 3.9 and 2.4.
- **No wallpaper:** even rain over 1800 dp is like itself, moved by 60 to 900 dp, by 0.18 to 0.23 at most (0.5 to 0.99
  before, at 315 dp).
- **Colours** (OKLab x 100, light wash and moderate): at a city rain and snow are 2.9 and 6.0 apart, rain and ice 4.5 and 8.9, snow
  and ice 2.9 and 5.8; close by 4.1 and 7.9, 6.3 and 11.4, 4.1 and 7.3. For eyes without green snow and ice are only 1.3 and 2.7
  apart at a city, 1.8 and 3.6 close by. The washes are as thin as on the web page, and less far apart than they were. Flecks and
  ticks tell snow and ice apart, fewer of them close by.
- **Hatching**, with sixteen coarse counties around New York and four of them under a warning, on 412 x 892 dp, on the machine that builds this and
  not on a phone: 7 to 20 ms for a piece of ground, up to 24 the first time, and 25 to 179 KB of texture; on a tablet of 2560 x 1440 dp up to 95 ms and
  1 MB, and up to 232 ms and 3.1 MB with the map turned by 45 degrees. 800 zones of 3000 corners each take 160 ms for a new answer, then 31. Each of the
  3230 counties, warned alone, is hatched at its middle at all eight zooms tried from 4 to 12. In pictures of
  `print.frag` at 2 dots a dp a pan by 37 dp gives the same lines to 1 of 255. From zoom 8.9999 to 9.0001 no dot changes by more than 19;
  where the ground goes to another step (8.5) .5 percent of the dots change by more than 60, with counties scattered at random up to 3.6 percent
  at zoom 5.55, and these go over in .4 seconds.
- **Words on the map**, on twelve pictures of this storm at 412 x 725 dp, against what lies within 1 dp of their strokes (the
  worst tenth of the dots): arrival times 7.7 and more, the words of the page 14.9, its signs 7.5 and more. Names of the land in
  the darkest rain and snow: 6.9 against the darkest fifth of the dots around them; without their rim black on that red is
  about 4. Words, signs and arrival times cover at most 10.8 percent of the glass, with
  a line above the scale and a touched warning; 8.0 with type twice as large and neither.
  The pictures were put together by a script from these shaders, this style and `MapFrame`,
  not by a phone.

## Tests

`map/**` in the JVM tests: motion against a storm with a known way, loop and pace, `PaintWay`, uniforms and reads of the
shaders, clock, choice of scans and what is asked again, layers with an old server, an empty answer and none, with finer numbers and without (`MapLayersTest`, `PaintLayersTest`), lines that keep off the ring of the place, warnings, hatched ground, seats, land.
`PaintFollowTest` holds the live camera against a map with bearing, padding and date line, runs MapLibre's two threads in small to
see that every picture gets its own camera (and that it would not with the remembered one, nor without the wait), and counts how far
words are from their ground. `PaintDeviceTest` paints a storm of its own on a real chip, lays land over it, sends the page to the
background and back, and forces the second way. With events of a finger that drags, throws, pinches and turns the map it copies the glass after each picture
and looks where black squares of the land are: at most 1.5 dots from where the camera of the paint puts them. `PaintedMapDeviceTest` opens the page itself with a storm and a land made up in the test
(`InventedWorld.kt`; tiles and radar are answered inside the process, no network), touches it, plays it at a city and from afar, where the
run must begin again and go on, taps nearer, sets large type and turns the phone. With an advisory of 288 made-up islands and a narrow warning in it, it looks for red lines on the land,
more of them at the border and under the warning, none on the lake and none beyond the border, looks again nearer, and waits until they have run out. It takes the whole screen as the system shows it, looks for rain in the west, dry paper in the east
and the blue ink of the waters on both. Close by it holds all the weather that went by in half a minute against the pace above, and asks for one clear edge
between flat paper and the wash. It opens with the smoke of last time on a server that has smoke but no cloud, no snow depth and no lightning, and looks that these three are not offered. It fails where land and paint do not come in one picture, and the log says it for every page. Its pictures are `map-*.png`. Both run in the
press lane (`scripts/run-press-device.sh`), which must pass there.

- **Net & brush optimizations (30 December 2026):** `field.frag` uses a 4-tap hardware-bilinear cubic B-spline at all zooms (4× fewer texture fetches close by); `paint.frag` emits bare washi early on dry/unmasked pixels and skips distant gap superellipse `pow()` math; `PaintPress` caches compiled GLES3 program binaries in `cacheDir/paint-programs`, compiles air/cloud/lightning shaders lazily, reuses pooled air/picture textures during drags, and skips instanced snow/ice marks when a scan has none. `NumberDesk` batches rendered road queries into one viewport snapshot + off-Main `RoadIndex` spatial grid instead of 40–172 main-thread MapLibre IPC round-trips, `MapOffer` uses a single `GET /api/radar/offers` call with fallback, and `PaintedMapScreen` displays a paper-etched cartographic distance scale bar at rest. None of the phone frame times have been measured on hardware yet.

## Limits

- **No phone has shown this yet.** Speed, heat, battery and memory are unknown, and so is whether MapLibre draws on a borrowed
  glass on every phone. The device tests compile and have not run. The steps between the threads were read from MapLibre's
  classes.
- The night has been seen only as still pictures made on a computer from what the app really tells the chip; nobody has seen it move or on a phone, and what its print costs there is not measured.
- The numbers come from one day of weather, 9 January 2024.
- Where no radar looks, the grey ruling for that and the red lines slant the same way; only the colour tells them apart there.
- The server has cloud, snow depth, smoke and lightning, and its answers were read and found sound; what the app paints of them has only been seen in pictures put together by a script, and nobody has timed them on a phone.
- Sleet and freezing rain are painted as rain or snow. Only words speak of them.
- While another view loads, its ground is paper; there is no coarser picture beneath.
- Names that step aside for the ring make room for others, and these may take the place of an arrival time.
- Where a name has stepped aside is asked of MapLibre by a dot of the glass (`MapNames`); that has only been tried in a script.
