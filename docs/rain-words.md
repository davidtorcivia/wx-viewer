# What the rain says

Lines on the map where the front stands at round times, a small reading at a spot that a finger touches, and one sentence
for TalkBack, which is not written on the map. The code is in `map/words`. All of it but
`RainWordsState`, `RainWordsLayer` and `MapNames` is plain Kotlin, tested on the JVM.

## One source

`RainOverTime` is the rain at a place and a time, in steps (`RainSteps`): light from 0.45 mm/h, steady 2.5, heavy 7.6, very
heavy 25.4; snow has its own. These are the steps of the alerts. `PaintedRain` reads them from the paint's own scans and
motion, with the server's laws from dBZ to mm/h. The paint's first coat begins lower, at 0.25 mm/h, so a pale wash may lie
where the words still say dry.

The sentence takes the server's minute when it lies within 5 minutes of the map's. When they differ more, it says "possible"
and "about". It never says dry where there is no radar, and when the radar is older than 10 minutes it
says of when it is, and nothing of the time after it.

## Reach

Lines and sentence promise heavy rain for 24 minutes after the last scan, very heavy rain for 20, and rain at all for the hour.
In the storm of 9 January 2024, moved along by its own motion, this share of the promised places had it within 6 minutes:

| minutes ahead | 6 | 18 | 24 | 60 |
| --- | --- | --- | --- | --- |
| heavy | .78 | - | .60 | .46 |
| very heavy | .81 | .65 | .56 | .18 |

One storm only; the numbers should be checked again with others.

## The lines speak of the map

They are of the heaviest rain that still comes to the glass, whatever it does at the person's place. The times together never
cover more than a twentieth of the glass, less in large type and beside a reading; when they would, the lines get fewer times.
They end where the time scale ends (`LinesRequest.until`): at the newest scan once it is ten minutes old.

## Putting it on the map

1. `val state = RainWordsState(scope, SurveyType(context))`. For each picture call `state.draw(moment, wall)` on the main
   thread. `state.onChanged` asks for one more. `state.told` is the sentence for TalkBack.
2. `RainWordsLayer(state, type)` over the map. Letters and the dot bring their own rim of paper (`Halo`).
3. When the map rests, `MapNames.read` gives the boxes of the names; pass them, with the words and signs of the page, as
   `Surroundings`. A reading lies on names, so the page hides those under it (`LandStyle.rooms`).

A time is shown only while its box is free: of other times, of names, of the furniture and of the glass's edge. When the
finger brings two together, they fade before they touch.

**Not tried on a phone.** MapLibre tells which names it has placed but not their boxes; `nameBox` measures them from the same
font, and has not been compared with a live map.

The test data `storm-2024-01-09.bin.gz` is made from NOAA's MRMS, which is in the public domain.
