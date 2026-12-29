package zone.disinfo.wx.map.words

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.map.screen.MapFrame
import zone.disinfo.wx.map.screen.MapSpan

class ArrivalLinesTest {
    private val around = Surroundings(listOf(HEAD, FOOT), NAMES)
    private val clock = PlaceClock(ATLANTA)

    /** The map with its words, moved by hand: the clock on the wall runs 50 ms a picture. */
    private inner class Show(var camera: Camera = CITY) {
        val planner = LinesPlanner()
        val stage = WordsStage()
        var plan = LinesPlan.NONE
        var wall = 1L

        fun at(
            r: RainOverTime,
            t: Long,
            settled: Boolean = true,
            still: Boolean = false,
        ): WordsFrame {
            plan =
                planner.plan(
                    LinesRequest(
                        r, camera, t, clock, around, JvmMeasure, settled = settled,
                    ),
                    plan,
                )
            stage.take(plan)
            return look(t, still)
        }

        fun look(t: Long, still: Boolean = false): WordsFrame {
            wall += 50
            return stage.frame(camera, t, around, RainInks(), wall, still)
        }
    }

    private fun kmEast(l: ArrivalLine, i: Int) = (l.x[i] - PLACE_X) * World.km(PLACE_Y)

    private fun kmSouth(l: ArrivalLine, i: Int) = (l.y[i] - PLACE_Y) * World.km(PLACE_Y)

    @Test
    fun aLineStandsWhereTheFrontStandsAtItsHour() {
        for (r in listOf(Invented.fromNorth(), Invented.turning(), Invented.splitting())) {
            val s = Show()
            s.at(r, storm("8:00"), still = true)
            assertTrue(s.plan.lines.isNotEmpty())
            for (l in s.plan.lines) for (i in l.x.indices step 4) {
                // Within a kilometre there is a place on either side of the step at that minute.
                val km = 1.0 / World.km(PLACE_Y)
                val near =
                    (0 until 16).map { k ->
                        val a = k * Math.PI / 8
                        r.strength(l.x[i] + km * Math.cos(a), l.y[i] + km * Math.sin(a), l.at)
                    }
                assertTrue("off the front", near.min() < l.step && near.max() >= l.step - .05f)
            }
        }
    }

    @Test
    fun frontsComeFromEveryQuarter() {
        val s = Show()
        s.at(Invented.fromNorth(), storm("8:00"), still = true)
        // Lines lie across the way, later ones further south, none behind the rain.
        val lines = s.plan.lines
        assertTrue(lines.size >= 2)
        for (l in lines) {
            val wide = abs(kmEast(l, 0) - kmEast(l, l.x.lastIndex))
            assertTrue(wide > 2 * abs(kmSouth(l, 0) - kmSouth(l, l.x.lastIndex)))
        }
        val south = lines.map { l -> l.y.indices.sumOf { kmSouth(l, it) } / l.y.size }
        assertEquals(south.sorted(), south)
        for ((a, b) in lines.zipWithNext()) assertEquals(b.at - a.at, a.every * 60_000L)
    }

    @Test
    fun aLineDependsOnItsHourAndNotOnTheHourShown() {
        val r = Invented.fromNorth()
        val a = Show().also { it.at(r, storm("8:01"), still = true) }.plan.lines
        val b = Show().also { it.at(r, storm("8:06"), still = true) }.plan.lines
        val both = a.flatMap { p -> b.filter { it.at == p.at }.map { p to it } }
        assertTrue(both.isNotEmpty())
        for ((p, q) in both) {
            assertTrue(p.x.contentEquals(q.x))
            assertTrue(p.y.contentEquals(q.y))
        }
    }

    @Test
    fun nothingIsPromisedPastTheReachOfTheForecast() {
        val r = Invented.fromNorth()
        for (t in listOf("8:00", "8:06", "8:11")) {
            val s = Show()
            s.at(r, storm(t), still = true)
            for (l in s.plan.lines)
                assertTrue(l.at <= r.lastScan + RainSteps.reachMinutes(l.step) * 60_000L)
        }
        // Rain that stands still, and rain that only withdraws, arrive nowhere.
        val still = InventedRain { x, _, _ -> if (x < 0) 4.5 else .2 }
        val leaving = InventedRain { x, _, t -> 2.5 - (x + t) / 2 }
        for (q in listOf(still, leaving)) {
            val s = Show()
            assertTrue(s.at(q, storm("8:00"), still = true).cuts.isEmpty())
        }
        // Where the radar does not see there is no front.
        val blind = InventedRain { x, _, t -> if (x > 0) Double.NaN else 3 - (x - t + 25) }
        val s = Show()
        s.at(blind, storm("8:00"), still = true)
        for (l in s.plan.lines) for (i in l.x.indices) assertTrue(kmEast(l, i) < 1)
    }

    @Test
    fun theLinesSpeakOfTheMapAndAgreeWithTheSentence() {
        val r = Invented.fromNorth()
        val story = RainStory.of(r, PLACE_X, PLACE_Y)
        val h = HeadlineTeller().tell(story, Occasion("Atlanta", clock, storm("8:00"), storm("8:00")))
        assertEquals(0, h.change!!.from)
        // Whatever comes to the place, the lines are of the heaviest that comes to the map.
        val s = Show()
        s.at(r, storm("8:00"), still = true)
        assertEquals(RainSteps.VERY_HEAVY, s.plan.step)
        // Where nothing heavier comes, rain at all has them.
        val light = InventedRain { x, _, t -> (1.6 - (x - t + 10) / 12).coerceIn(.0, 1.6) }
        val soft = Show()
        soft.at(light, storm("8:00"), still = true)
        assertEquals(RainSteps.LIGHT, soft.plan.step)
        assertEquals("rain", soft.plan.lines.first().figure.caption)
        // The words and the lines agree: the headline's minute lies where the lines say it does.
        val front = Fronts.trace(Sheet(Region.of(CITY), h.change!!.at, r), RainSteps.LIGHT)
        val near =
            front.walks.minOf { w ->
                (0 until w.size).minOf {
                    hypot(
                        front.region.west + w.x[it] / front.region.scale - PLACE_X,
                        front.region.north + w.y[it] / front.region.scale - PLACE_Y,
                    )
                }
            } * World.km(PLACE_Y)
        assertTrue("$near km between headline and line", near < 1.6)
    }

    @Test
    fun theInventedFrontsNeverOverlap() {
        for ((name, make) in
            listOf(
                "north" to Invented::fromNorth,
                "turning" to Invented::turning,
                "splitting" to Invented::splitting,
            )) {
            val r = make(storm("8:00"))
            val s = Show()
            var seen = 0
            var t = storm("7:50")
            while (t < storm("8:20")) {
                val f = s.at(r, t)
                assertEquals("$name at ${clock.short(t)}", emptyList<String>(), Judge.faults(f, CITY, around))
                seen += f.times.size
                t += 5_000
            }
            assertTrue("$name shows its times", seen > 200)
        }
    }

    @Test
    fun aFrontThatTearsHasALineOnEitherSide() {
        val r = Invented.splitting()
        val s = Show()
        var most = 0
        var t = storm("7:50")
        while (t < storm("8:12")) {
            s.at(r, t, still = true)
            most = maxOf(most, s.plan.lines.groupBy { it.at }.values.maxOfOrNull { it.size } ?: 0)
            t += 60_000
        }
        assertEquals(2, most)
        // The southern half is dead by 8:25: nothing is drawn there any more.
        val f = Fronts.trace(Sheet(Region.of(CITY), storm("8:20"), r), 4)
        val g = Fronts.trace(Sheet(Region.of(CITY), storm("8:05"), r), 4)
        assertEquals(1, f.walks.size)
        assertEquals(2, g.walks.size)
    }

    @Test
    fun theWholeStormWithoutOneOverlap() {
        val whole = StormRain.small()
        // Live: each scan comes in at its own minute and the lines are planned anew.
        val s = Show()
        val seen = HashMap<Pair<Long, Int>, Pair<Double, Double>>()
        var times = 0
        var moved = 0
        var known: RainOverTime? = null
        val scans = (802..844 step 6).associateWith { whole.knownAt(it.toDouble()) }
        var t = storm(803.0)
        while (t < storm(849.0)) {
            val minute = (t - storm(0.0)) / 60_000
            val r = scans.getValue(scans.keys.last { it <= minute })
            val f = s.at(r, t)
            assertEquals(clock.short(t), emptyList<String>(), Judge.faults(f, CITY, around))
            times += f.times.size
            // One hour's line, one place for its time, until a new scan moves the line itself.
            for ((at, same) in s.plan.lines.groupBy { it.at to it.step }) {
                val l = same.singleOrNull() ?: continue
                val before = seen.put(at, l.timeX to l.timeY) ?: continue
                if (hypot(before.first - l.timeX, before.second - l.timeY) * CITY.scale > 1.5 && r === known) moved++
            }
            known = r
            seen.keys.retainAll(s.plan.lines.map { it.at to it.step }.toSet())
            t += 4_000
        }
        assertTrue("times are shown", times > 400)
        assertEquals("times that moved without a new scan", 0, moved)
    }

    @Test
    fun theFingerMayDoWhatItLikes() {
        val r = StormRain.small()
        val s = Show()
        val random = java.util.Random(7)
        var camera = CITY
        var t = storm(815.0)
        var times = 0
        repeat(40) { turn ->
            val dx = (random.nextDouble() - .5) * 16
            val dy = (random.nextDouble() - .5) * 16
            val dz = (random.nextDouble() - .5) * .06
            val dt = ((random.nextDouble() - .5) * 8000).toLong()
            repeat(12) { i ->
                if (turn % 3 != 2) {
                    camera =
                        camera.copy(
                            x = (camera.x + dx / camera.scale).coerceIn(PLACE_X - 6e-5, PLACE_X + 6e-5),
                            y = (camera.y + dy / camera.scale).coerceIn(PLACE_Y - 9e-5, PLACE_Y + 9e-5),
                            zoom = (camera.zoom + dz).coerceIn(8.6, 12.6),
                        )
                    t = (t + dt).coerceIn(storm(806.0), storm(843.0))
                }
                s.camera = camera
                val f = if (i % 3 == 0) s.at(r, t, settled = turn % 3 == 2) else s.look(t)
                assertEquals(emptyList<String>(), Judge.faults(f, camera, around))
                times += f.times.size
            }
        }
        assertTrue(times > 60)
    }

    @Test
    fun aTimeStaysOnItsSpotOfLandWhileTheMapMoves() {
        val r = Invented.fromNorth()
        val s = Show()
        s.at(r, storm("8:00"), still = true)
        val was = s.plan.lines.associate { it.at to (it.timeX to it.timeY) }
        for (i in 1..20) {
            s.camera = CITY.copy(x = CITY.x + i * 2 / CITY.scale)
            s.at(r, storm("8:00"), settled = false)
            for (l in s.plan.lines) was[l.at]?.let { assertEquals(it, l.timeX to l.timeY) }
        }
    }

    @Test
    fun minutesBetweenLinesFollowTheZoom() {
        val r = Invented.fromNorth()
        val every =
            listOf(6.0, 7.5, 9.4, 11.0, 13.0).map { z ->
                val s = Show(CITY.copy(zoom = z, y = PLACE_Y))
                s.planner.plan(
                    LinesRequest(r, s.camera, storm("8:00"), clock, Surroundings(), JvmMeasure)
                )
                    .every
            }
        val shown = every.filter { it > 0 }
        assertTrue("$every", shown.size >= 3 && shown == shown.sortedDescending())
        assertTrue(shown.all { it in LinesPlanner.EVERY })
    }

    @Test
    fun cutsSwellAndRunOutAndBreakForWords() {
        val s = Show()
        val f = s.at(Invented.splitting(), storm("8:00"), still = true)
        val c = f.cuts.first()
        fun thick(cut: Int, at: Int): Float {
            val o = cut * Cuts.CORNERS * 2
            val r = Cuts.CORNERS - 1 - at
            return hypot(
                c.outline[o + 2 * at] - c.outline[o + 2 * r],
                c.outline[o + 2 * at + 1] - c.outline[o + 2 * r + 1],
            )
        }
        val middle = c.count / 2
        assertTrue(thick(middle, 3) > 1.8f * thick(middle, Cuts.STEPS))
        val all = (0 until c.count).map { thick(it, 3) }
        assertTrue("the line runs out", all.min() < .75f * all.max())
    }

    @Test
    fun aReadingStandsAtItsSpotAndNoTimeLiesOnIt() {
        val r = Invented.fromNorth()
        val figure = SpotWords("Heavy rain", "Flood Warning until 9:15 AM", 3, PrecipKind.RAIN).figure(1f, 412f, 725f, JvmMeasure)
        for (still in listOf(true, false)) {
            val s = Show()
            var met = 0
            // Under the finger: everywhere, also on the times themselves and at the rim of the glass.
            val first = s.at(r, storm("8:00"), still = true)
            val spots = first.times.map { (it.left + it.right) / 2 to (it.top + it.bottom) / 2 } +
                listOf(4f to 300f, 408f to 300f, 206f to 3f, 206f to 655f, 100f to 400f, 300f to 200f)
            for ((x, y) in spots) {
                val reading = Reading(CITY.worldX(x, y), CITY.worldY(x, y), figure, RainInks().rain)
                var t = storm("8:00")
                while (t < storm("8:12")) {
                    s.wall += 50
                    s.plan = s.planner.plan(LinesRequest(r, CITY, t, clock, around, JvmMeasure), s.plan)
                    s.stage.take(s.plan)
                    val f = s.stage.frame(CITY, t, around, RainInks(), s.wall, still, 1f, reading)
                    val b = f.reading!!
                    assertTrue("$b leaves the glass", b.inside(Box(0f, 0f, 412f, 725f)) >= 0)
                    assertTrue("$b is far from $x, $y", b.gap(Box(x, y, x, y)) < 24)
                    for (o in f.times) assertTrue("$o on $b", o.gap(b) >= 0)
                    for (c in f.cuts) for (i in 0 until c.outline.size / 2)
                        assertTrue("a line through it", !b.holds(c.outline[2 * i], c.outline[2 * i + 1]))
                    assertEquals(x, f.dot!!.x, .1f)
                    met += f.times.size
                    t += 30_000
                }
            }
            assertTrue("the times that do not touch it stay", met > 100)
            // Gone from the glass, it is gone; and without it the times are back.
            val away = Reading(CITY.worldX(-20f, 300f), CITY.worldY(-20f, 300f), figure, 0)
            assertEquals(null, s.stage.frame(CITY, storm("8:00"), around, RainInks(), s.wall + 50, true, 1f, away).reading)
        }
    }

    /** The scale refuses the hour after an old scan; so do the lines. */
    @Test
    fun anOldScanTellsNoArrivals() {
        val r = Invented.fromNorth()
        val scan = r.lastScan / 1000.0
        fun plan(shown: Long, age: Double, live: Boolean) = MapSpan(scan + age * 60, scan).let { span ->
            LinesPlanner().plan(
                LinesRequest(
                    r, CITY, shown, clock, around, JvmMeasure, until = (span.until * 1000).toLong(),
                    after = if (live) (span.now * 1000).toLong() else Long.MIN_VALUE,
                )
            ).lines
        }
        assertTrue(plan(r.lastScan, 0.0, true).isNotEmpty())
        assertTrue(plan(r.lastScan + 9 * 60_000, 9.0, true).isNotEmpty())
        // Ten minutes, twenty-three, five hours: nothing is to come, whatever the last scan carried.
        for (age in listOf(10.0, 23.0, 300.0)) {
            assertEquals(emptyList<ArrivalLine>(), plan(r.lastScan, age, true))
            // Of the minutes before that scan the radar knows what came.
            val seen = plan(r.lastScan - 12 * 60_000, age, false)
            assertTrue(seen.isNotEmpty() && seen.all { it.at <= r.lastScan })
        }
        // A map that stands at its scan, for motion is unwelcome, does not announce what the clock has passed.
        val still = plan(r.lastScan, 7.0, true)
        assertTrue(still.isNotEmpty() && still.all { it.at > r.lastScan + 7 * 60_000 })
        // Lines that stand when the scan turns old are gone within a quarter of a second.
        val s = Show()
        repeat(20) { s.at(r, storm("8:09")) }
        assertTrue(s.look(storm("8:09")).cuts.isNotEmpty())
        s.stage.take(LinesPlan.NONE)
        val fading = List(6) { s.look(storm("8:09")) }
        assertTrue(fading.first().cuts.first().alpha > .2f && fading.last().cuts.isEmpty() && fading.last().times.isEmpty())
    }

    @Test
    fun aReadingKeepsOffTheSignsOfThePage() {
        val foot = MapFrame(412f, 725f, 24f, 24f).taken(noticed = false, strayed = true)
        val signs = foot.filter { it.top > 400 }.minOf { it.top }
        val figure = SpotWords("Rain", null, 2, PrecipKind.RAIN).figure(1f, 412f, 725f, JvmMeasure)
        for (x in 6..406 step 8) for (y in 30..700 step 8) {
            val at = Reading(CITY.worldX(x.toFloat(), y.toFloat()), CITY.worldY(x.toFloat(), y.toFloat()), figure, 0)
            val f = WordsStage().frame(CITY, storm("8:00"), Surroundings(foot), RainInks(), 1, true, 1f, at)
            // Only a spot among the signs themselves may have no such room beside it.
            val free = foot.minOf { it.gap(Box(x - .5f, y - .5f, x + .5f, y + .5f)) }
            if (free > 24) assertTrue("$x $y ${f.reading}", foot.all { it.gap(f.reading!!) >= 8 })
            if (y > 80 && y < signs) assertTrue("$x $y ${f.reading}", foot.all { it.gap(f.reading!!) >= 0 })
            f.dot?.let { d -> assertTrue("$x $y", foot.none { it.holds(d.x, d.y, 4.9f) }) }
            // Under a sign the finger has the sign, and never the map.
            if (y in 100..540 && free > 5.5f) assertTrue("$x $y", f.dot != null)
        }
    }

    @Test
    fun largeTypeLeavesTheMapToBeSeen() {
        for (glass in listOf(CITY, CITY.copy(width = 320f, height = 480f), CITY.copy(width = 780f, height = 360f)))
            for (large in listOf(1f, 1.3f, 1.6f)) for (r in listOf(Invented.fromNorth(), Invented.splitting())) {
                val plan = LinesPlanner().plan(LinesRequest(r, glass, storm("8:00"), clock, Surroundings(), JvmMeasure, largeType = large))
                val boxes = plan.lines.map { it.figure.box(0f, 0f) }
                assertTrue("$large on ${glass.width}", boxes.sumOf { it.area.toDouble() } <= LinesPlanner.SHARE * glass.width * glass.height)
            }
    }

    @Test
    fun landWithoutNamesIsChosen() {
        // Names everywhere but in a strip: the times go to the strip.
        val names = (0..11).flatMap { j ->
            listOf(0f to 78f, 152f to 412f).map { (from, to) ->
                LandBox(CITY.worldX(0f, j * 60f), CITY.worldY(0f, j * 60f), from, 0f, to, 40f)
            }
        }
        val s = Show()
        val plan =
            s.planner.plan(
                LinesRequest(
                    Invented.fromNorth(), CITY, storm("8:00"), clock, Surroundings(listOf(HEAD, FOOT), names), JvmMeasure,
                )
            )
        assertTrue(plan.lines.isNotEmpty())
        for (l in plan.lines) assertEquals(115f, CITY.screenX(l.timeX, l.timeY), 14f)
    }

    @Test
    fun aNameIsBoxedAsItIsSet() {
        val layer = NameLayer("town", { 15f }, widest = 6f)
        val one = nameBox(-84.37, 33.78, "Marietta", layer, 9.4, JvmMeasure)
        val two = nameBox(-84.37, 33.78, "Peachtree Corners", layer, 9.4, JvmMeasure)
        assertEquals(18f, one.bottom - one.top, .1f)
        assertEquals(36f, two.bottom - two.top, .1f)
        assertTrue(one.right - one.left in 45f..75f)
        assertTrue(two.right - two.left < 90f)
    }

    @Test
    fun theFontsHaveEveryLetterTheMapSets() {
        for (c in "0123456789:noonmidnight") assertTrue("$c", JvmMeasure.has(Face.SURVEY, c))
        for (kind in PrecipKind.entries) for (step in 1..4)
            for (c in LinesPlanner.caption(step, kind))
                assertTrue("$kind: $c", JvmMeasure.has(Face.SURVEY_ITALIC, c))
        assertTrue(JvmMeasure.width("8:40", Face.SURVEY, 20f, 0f) in 28f..48f)
    }
}
