package zone.disinfo.wx.map.screen

import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.TemperatureUnit
import zone.disinfo.wx.data.UnitPreferences
import zone.disinfo.wx.data.WindUnit
import zone.disinfo.wx.map.paint.AirGround
import zone.disinfo.wx.map.paint.AirHour
import zone.disinfo.wx.map.paint.AirInks
import zone.disinfo.wx.map.paint.AirMinute
import zone.disinfo.wx.map.paint.PaintCamera
import zone.disinfo.wx.map.paint.WarmLines
import zone.disinfo.wx.map.words.AirWords
import zone.disinfo.wx.map.words.Box
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.Halo
import zone.disinfo.wx.map.words.JvmMeasure
import zone.disinfo.wx.ui.RadarFrame
import zone.disinfo.wx.ui.RadarFrames
import zone.disinfo.wx.ui.RadarGrid
import zone.disinfo.wx.ui.RadarGridMeta

class MapAirTest {
    private val now = 1_800_000_000L
    private val meta = RadarGridMeta(-90.0, 40.0, .1, 11, 11, 1.0, "mph", false, true)

    private fun frame(minutes: Int, src: String = "rtma", field: String = "wind") = RadarFrame(now + minutes * 60, src, field = "$field/$src/$minutes", fieldName = field, grid = meta)
    private val seen = (-165..-45 step 15).map { frame(it) }
    private val told = (-60..300 step 60).map { frame(it, "rrfs") }

    @Test
    fun whatWasMeasuredComesFirstAndTheForecastGoesOnFromIt() {
        val row = AirPlan.row(seen, told, now)
        assertEquals(listOf(-120, -105, -90, -75, -60, -45, 0, 60, 120), row.map { ((it.time - now) / 60).toInt() })
        assertEquals(listOf("rtma", "rrfs"), row.takeLast(4).map { it.source }.distinct())
        // Data Saver: every second, but always the newest.
        assertEquals(listOf(-105, -75, -45, 0, 60, 120), AirPlan.row(seen, told, now, thin = true).map { ((it.time - now) / 60).toInt() })
        // One of the two alone does too.
        assertEquals(listOf(-60, 0, 60, 120), AirPlan.row(emptyList(), told, now).map { ((it.time - now) / 60).toInt() })
        assertEquals(-45, ((AirPlan.row(seen, emptyList(), now).last().time - now) / 60).toInt())
        assertTrue(AirPlan.row(emptyList(), emptyList(), now).isEmpty())
    }

    @Test
    fun aMinuteLiesBetweenTwoSheets() {
        val row = AirPlan.row(seen, told, now)
        val m = AirPlan.at(row, now + 1800.0)!!
        assertEquals(now, m.a.time)
        assertEquals(now + 3600, m.b!!.time)
        assertEquals(.5f, m.over, 1e-6f)
        assertNull(AirPlan.at(row, now - 900.0 * 3)!!.b)
        // Over a long hole nothing is made up, and long after the last sheet nothing is known.
        val holed = listOf(frame(-120), frame(60))
        assertEquals(AirMoment(holed[0], null, 0f), AirPlan.at(holed, now - 3600.0))
        assertEquals(AirMoment(holed[1], null, 0f), AirPlan.at(holed, now.toDouble()))
        assertNull(AirPlan.at(holed, now + 4 * 3600.0))
        assertNull(AirPlan.at(emptyList(), now.toDouble()))
    }

    @Test
    fun theScaleIsDrawnThroughUntilNowAndDottedAfterIt() {
        val row = AirPlan.row(seen, told, now)
        val all = AirPlan.span(row, { true }, now + 20.0, true)
        assertEquals(now.toDouble(), all.scan!!, 0.0)
        assertTrue(all.fresh && all.tells)
        assertEquals(now + 20.0, all.live, 0.0)
        assertEquals(now + 3600.0, all.until, 0.0)
        // Only what is here without a hole can be shown.
        val some = AirPlan.span(row, { it.time >= now - 3600 }, now.toDouble(), false)
        assertEquals(now - 3600.0, some.first, 0.0)
        // Without the forecast the last sheet says how old it is.
        val old = AirPlan.span(AirPlan.row(seen, emptyList(), now), { true }, now.toDouble(), true)
        assertEquals(now - 2700.0, old.live, 0.0)
        assertFalse(old.fresh || old.tells)
        assertNull(AirPlan.span(emptyList(), { true }, now.toDouble(), false).scan)
    }

    @Test
    fun theWindIsToldInFewWords() {
        assertEquals("14 mph" to "from the west, gusts 21", WindAt(14.0, 0.0, 21.2).words(UnitPreferences()))
        assertEquals("23 km/h" to "from the north", WindAt(0.0, -14.0, null).words(UnitPreferences(windUnit = WindUnit.KMH)))
        assertEquals("14 mph" to "from the southeast", WindAt(-10.0, 10.0, 14.0).words(UnitPreferences()))
        assertEquals("Calm" to "gusts 6 mph", WindAt(.2, .1, 6.0).words(UnitPreferences()))
        val ways = listOf(0.0 to -1.0, -1.0 to -1.0, -1.0 to 0.0, -1.0 to 1.0, 0.0 to 1.0, 1.0 to 1.0, 1.0 to 0.0, 1.0 to -1.0)
        assertEquals(listOf("North", "Northeast", "East", "Southeast", "South", "Southwest", "West", "Northwest"), ways.map { (u, v) -> WindAt(u * 9, v * 9, null).from })
    }

    @Test
    fun theWarmthIsToldInFewWords() {
        assertEquals("41°" to null, WarmthAt(41.2).words(UnitPreferences()))
        assertEquals("5°" to null, WarmthAt(41.0).words(UnitPreferences(temperatureUnit = TemperatureUnit.C)))
        assertEquals("0°" to null, WarmthAt(31.8).words(UnitPreferences(temperatureUnit = TemperatureUnit.C)))
        assertEquals("Freezing", WarmWords.text(32f, UnitPreferences()))
        assertEquals("-4°", WarmWords.text(24.8f, UnitPreferences(temperatureUnit = TemperatureUnit.C)))
        assertEquals(MapLayer.TEMPERATURE, MapLayer.of("TEMPERATURE"))
    }

    @Test
    fun theShoresWanderAndAnotherMinuteIsLaidUponThem() {
        val ground = AirGround.around(PaintCamera.at(37.0, -84.0, 6.0, 40f, 40f))
        fun hour(g: AirGround = ground) = AirHour(g, FloatArray(g.columns * g.rows * 4))
        val a = hour()
        val b = hour()
        val tide = AirTide()
        assertFalse(tide.step(null, .1f, false))
        assertTrue(tide.step(AirMinute(a, b, .1f), .1f, false))
        repeat(8) { tide.step(AirMinute(a, b, .1f), .1f, false) }
        // On the same way nothing is laid over: the numbers themselves go on, also into the next hour.
        assertFalse(tide.step(AirMinute(a, b, .2f), .1f, false))
        assertEquals(listOf(AirMinute(a, b, .2f) to 1f), tide.shown)
        assertEquals(0f, AirMinute(a, b, 1f).apart(AirMinute(b, a, 0f)), 1e-6f)
        // A leap in time, and another piece of ground.
        for (to in listOf(AirMinute(a, b, .9f), AirMinute(hour(ground.copy(left = ground.left + 9)), null, 0f))) {
            assertTrue(tide.step(to, .1f, false))
            assertEquals(2, tide.shown.size)
            assertEquals(1f, tide.shown.first().second, 0f)
            var steps = 0
            while (tide.step(to, .1f, false)) steps++
            assertTrue("$steps", steps in 3..6)
            assertEquals(listOf(to to 1f), tide.shown)
        }
        // Until the next one is worked out what stands there stays, and it is asked for again.
        val stands = tide.shown
        assertFalse(tide.step(null, .1f, false))
        assertEquals(stands, tide.shown)
        // Without motion it is there at once.
        assertFalse(tide.step(AirMinute(a, b, .5f), .1f, true))
        assertEquals(listOf(AirMinute(a, b, .5f) to 1f), tide.shown)
    }

    @Test
    fun aNumberStandsOnItsLineOrNowhere() {
        val camera = Camera(.27, .39, 9.4, 412f, 892f)
        val words = AirWords(JvmMeasure)
        fun spot(x: Float, y: Float, level: Float, turn: Float = 0f) = WarmLines.Spot(camera.worldX(x, y), camera.worldY(x, y), turn, level)
        val sign = Box(0f, 0f, 140f, 60f)
        val name = Box(180f, 380f, 240f, 402f)
        val lines = listOf(
            listOf(spot(70f, 40f, 32f), spot(210f, 390f, 32f), spot(300f, 200f, 32f, 60f)),
            listOf(spot(310f, 190f, 34f), spot(100f, 600f, 34f)),
            listOf(spot(250f, 700f, 36f)),
        )
        var warmest = emptyList<AirSpots.Sounding>()
        fun set(roads: (Box) -> Int) = WarmWords.place(lines, camera, words, 1f, UnitPreferences(), listOf(sign), listOf(name), warmest, roads)
        val free = set { 0 }
        // Freezing is set first; the others in the order in which they are hardest to place.
        assertEquals("Freezing", free.first().text)
        assertEquals(listOf("34°", "36°", "Freezing"), free.map { it.text }.sorted())
        assertEquals(60f, free.first().turn, 0f)
        val all = lines.flatten().map { it.x to it.y }
        assertTrue(free.all { (it.x to it.y) in all })
        // Roads: one may be crossed where there would be no numbers, two meet nowhere under one.
        assertEquals(3, set { 1 }.size)
        assertTrue(set { 2 }.isEmpty())
        // The warmest spot has its own number, and none where a line says the same already.
        warmest = listOf(AirSpots.Sounding(60f, 45f, 37.2f), AirSpots.Sounding(200f, 520f, 37.1f), AirSpots.Sounding(300f, 520f, 36.4f))
        val top = set { 0 }.single { it.size == WarmWords.TOP }
        assertEquals("37°", top.text)
        assertEquals(200f, camera.screenX(top.x, top.y), .01f)
        assertEquals(WarmWords.ground(37.1f), top.ground)
        warmest = listOf(AirSpots.Sounding(200f, 520f, 36.2f))
        assertTrue(set { 0 }.none { it.size == WarmWords.TOP })
        // A line has one number; where it is long a second, far from the first; and another line of the same degrees one of its own.
        fun numbers(vararg lines: List<WarmLines.Spot>) = WarmWords.place(lines.toList(), camera, words, 1f, UnitPreferences(), emptyList(), emptyList()) { 0 }.size
        assertEquals(1, numbers(listOf(spot(90f, 200f, 34f), spot(300f, 400f, 34f))))
        assertEquals(2, numbers(listOf(spot(90f, 200f, 34f), spot(120f, 230f, 34f), spot(300f, 700f, 34f))))
        assertEquals(1, numbers(listOf(spot(90f, 200f, 34f)), listOf(spot(150f, 260f, 34f))))
        assertEquals(2, numbers(listOf(spot(90f, 200f, 34f)), listOf(spot(300f, 300f, 34f))))
        // A short line whose only place a long one would like too still has its number.
        assertTrue(WarmWords.place(listOf(listOf(spot(200f, 500f, 34f), spot(100f, 300f, 34f)), listOf(spot(204f, 504f, 44f))), camera, words, 1f, UnitPreferences(), emptyList(), emptyList()) { 0 }.map { it.text }.containsAll(listOf("34°", "44°")))
        // The word of the layer has the ground it stands on, and paper where that ends beside it.
        val room = Box(0f, 40f, 140f, 88f)
        assertEquals(WarmWords.ground(50f), AirGrounds.under(AirInks.Warmth, room) { _, _ -> 50.0 })
        assertEquals(Halo.PAPER, AirGrounds.under(AirInks.Warmth, room) { _, y -> if (y < 100) 50.0 else null })
        assertEquals(-60f, AirWords.upright(120f), 0f)
        assertEquals(80f, AirWords.upright(-100f), 0f)
    }

    /** [east]: half metres a second in each sheet. */
    private fun sheet(east: Int) = RadarGrid(meta, ByteArray(242) { if (it < 121) east.toByte() else 0 })

    @Test
    fun theNearestSheetsComeFirstAndASpotIsReadBetweenThem() = runBlocking {
        val asked = ArrayList<RadarFrame>()
        val air = MapAir(
            CoroutineScope(Dispatchers.Unconfined),
            { field, part, _ -> RadarFrames((if (part == "now") seen else told).map { it.copy(field = it.field!!.replace("wind", field), fieldName = field) }) },
            { f -> asked += f; if (f.time == now - 60 * 60) throw IOException("gone") else sheet(if (f.time >= now + 3600) 20 else 10) },
            { now }, {},
        )
        air.show(MapLayer.WIND)
        assertEquals(listOf(0, 60, 120, -45), asked.take(4).map { ((it.time - now) / 60).toInt() })
        assertTrue(asked.all { it.fieldName == "wind" })
        assertTrue(air.whole && !air.missed)
        // One that cannot be had is left out.
        assertTrue(air.row.none { it.time == now - 60 * 60 })
        assertEquals(15 * 1.11847, air.wind(-89.5, 39.5, now + 1800.0)!!.mph, 1e-3)
        assertNull(air.wind(-89.5, 39.5, now + 1800.0)!!.gust)
        assertNull("beyond the sheet", air.wind(-70.0, 39.5, now + 1800.0))
        air.beside(now + 1800.0)
        assertEquals(listOf("gust", "gust"), asked.takeLast(2).map { it.fieldName })
        assertTrue(air.wind(-89.5, 39.5, now + 1800.0)!!.gust != null)
        air.show(MapLayer.RAIN)
        assertTrue(air.row.isEmpty())
    }

    @Test
    fun withoutTheServerWhatWasSavedIsShown() = runBlocking {
        val air = MapAir(
            CoroutineScope(Dispatchers.Unconfined),
            { _, _, saved -> if (saved) RadarFrames(seen, savedAt = 77) else throw IOException("away") },
            { sheet(8) }, { now }, {},
        )
        air.show(MapLayer.WIND)
        assertEquals(77L, air.savedAt)
        assertTrue(air.missed && air.row.isNotEmpty())
    }

    @Test
    fun theLastChoiceIsKeptAndTheRainIsTheFirst() {
        assertEquals(MapLayer.RAIN, MapLayer.of(null))
        // One that some later version knows and this one does not.
        assertEquals(MapLayer.RAIN, MapLayer.of("FOG"))
        assertEquals(MapLayer.CLOUD, MapLayer.of("CLOUD"))
        assertEquals(MapLayer.WIND, MapLayer.of("WIND"))
        assertEquals("Rain", MapLayer.entries.first().word)
    }

    @Test
    fun numbersKeepOffSignsNamesRoadsAndEachOther() {
        val camera = Camera(.27, .39, 9.4, 412f, 892f)
        fun box(x: Float, y: Float) = Box(x - 14, y - 9, x + 14, y + 9)
        val sign = Box(0f, 0f, 140f, 60f)
        val name = Box(180f, 380f, 240f, 402f)
        // Roads run along the middle and across it.
        val road = { b: Box -> b.top < 500 && b.bottom > 500 || b.left < 300 && b.right > 300 }
        // Strongest in the lower right, nothing known on the left rim.
        fun value(x: Float, y: Float) = if (x < 20) null else 10 + x / 20 + y / 60
        val all = AirSpots.soundings(412f, 892f, ::value)
        assertTrue(all.all { it.x > 60 } && all.zipWithNext().all { (a, b) -> a.value >= b.value })
        val set = AirSpots.place(all, camera, ::box, listOf(sign), listOf(name)) { if (road(it)) 2 else 0 }
        val boxes = set.map { (x, y) -> box(camera.screenX(x, y), camera.screenY(x, y)) }
        assertEquals(AirSpots.MOST, boxes.size)
        val top = all.first { s -> box(s.x, s.y).let { !road(it) && it.inside(Box(0f, 0f, 412f, 892f)) >= 8 } }
        assertEquals(top.x, camera.screenX(set[0].first, set[0].second), .01f)
        assertEquals(top.y, camera.screenY(set[0].first, set[0].second), .01f)
        val says = boxes.map { b -> Math.round(value((b.left + b.right) / 2, (b.top + b.bottom) / 2)!!) }
        for ((i, b) in boxes.withIndex()) {
            assertTrue(b.gap(sign) >= 9.9f && b.gap(name) >= 3.9f && !road(b))
            for (j in 0 until i) {
                val far = Math.hypot((b.left - boxes[j].left).toDouble(), (b.top - boxes[j].top).toDouble())
                assertTrue("$far", far >= 104 && says[i] != says[j])
            }
        }
        // A wind that is hardly one has no number.
        assertTrue(AirSpots.place(all, camera, ::box, emptyList(), emptyList(), least = 99f) { 0 }.isEmpty())
        // Where a road is everywhere there is no number, and the land is not asked without end.
        var asks = 0
        assertTrue(AirSpots.place(all, camera, ::box, emptyList(), emptyList()) { asks++; 2 }.isEmpty())
        assertTrue("$asks", asks <= 48)
        // On a single road only the first may lie.
        assertEquals(1, AirSpots.place(all, camera, ::box, emptyList(), emptyList()) { 1 }.size)
        // The wind fills what is left: many more, well apart, on no name and no sign, and the first are the same.
        val full = WindWords.place(all, camera, ::box, listOf(sign), listOf(name)) { if (road(it)) 2 else 0 }
        assertEquals(set, full.take(set.size))
        assertTrue("${full.size}", full.size in 14..AirSpots.FULL)
        val places = full.map { (x, y) -> camera.screenX(x, y) to camera.screenY(x, y) }
        for ((i, p) in places.withIndex()) {
            val b = box(p.first, p.second)
            assertTrue(b.gap(sign) >= 9.9f && b.gap(name) >= AirSpots.CLEAR - .1f)
            for (j in 0 until i) assertTrue(hypot(p.first - places[j].first, p.second - places[j].second) >= AirSpots.WIDE - .1f)
        }
        // A road is only crossed where there is no other place far and wide: most stand beside them.
        assertTrue(full.count { (x, y) -> road(box(camera.screenX(x, y), camera.screenY(x, y))) } < full.size / 2)
        // No large part of the glass is without one.
        for (s in all) if (box(s.x, s.y).let { !road(it) && it.gap(sign) >= 10 && it.gap(name) >= 4 && it.inside(Box(0f, 0f, 412f, 892f)) >= 8 })
            assertTrue("${s.x} ${s.y}", places.minOf { (x, y) -> hypot(x - s.x, y - s.y) } < 160)
        asks = 0
        // Over a city, where a road is everywhere, it has its numbers all the same, spread over the glass.
        val city = WindWords.place(all, camera, ::box, emptyList(), emptyList()) { asks++; 2 }.map { (x, y) -> camera.screenX(x, y) to camera.screenY(x, y) }
        assertTrue("${city.size}", city.size in 14..AirSpots.FULL)
        for (left in listOf(true, false)) for (upper in listOf(true, false)) assertTrue("$left $upper", city.count { (x, y) -> (x < 206) == left && (y < 446) == upper } >= 2)
        assertTrue("$asks", asks <= 112)
    }

    @Test
    fun betweenTheLinesStandsHowWarmItIsThere() {
        val camera = Camera(.27, .39, 6.0, 412f, 892f)
        val all = AirSpots.soundings(412f, 892f) { x, y -> 40 + x / 60 + y / 90 }
        val line = WarmLines.Spot(camera.worldX(200f, 300f), camera.worldY(200f, 300f), 60f, 46f)
        val out = WarmWords.place(listOf(listOf(line)), camera, AirWords(JvmMeasure), 1f, UnitPreferences(), emptyList(), emptyList(), all) { 1 }
        assertTrue("${out.size}", out.size in 12..20)
        for (m in out) {
            val x = camera.screenX(m.x, m.y)
            val y = camera.screenY(m.x, m.y)
            if (m.turn == 0f) assertEquals("at $x $y", WarmthAt((40 + x / 60 + y / 90).toDouble()).words(UnitPreferences()).first, m.text)
        }
    }

    @Test
    fun nothingStrongerThanANumberIsWithoutOne() {
        val camera = Camera(.27, .39, 6.0, 412f, 892f)
        fun box(x: Float, y: Float) = Box(x - 28, y - 9, x + 28, y + 9)
        fun hill(x: Float, y: Float, x0: Float, y0: Float) = Math.exp(-((x - x0) * (x - x0) + (y - y0) * (y - y0)) / 9000.0).toFloat()
        // A gale at the right rim, a fresh wind in the lower left, a breeze above; and one lone number that has nothing to do with its neighbours.
        fun value(x: Float, y: Float) = if (hypot(x - 102, y - 306) < 7) 60f else 6 + 34 * hill(x, y, 400f, 420f) + 20 * hill(x, y, 90f, 700f) + 6 * hill(x, y, 120f, 160f)
        val all = AirSpots.soundings(412f, 892f, ::value)
        assertTrue(all.none { it.value > 45 })
        // Names lie thick where it blows hardest.
        val names = listOf(Box(330f, 390f, 412f, 440f))
        val set = AirSpots.place(all, camera, ::box, emptyList(), names) { 0 }.map { (x, y) -> camera.screenX(x, y) to camera.screenY(x, y) }
        assertTrue(hypot(set[0].first - 400, set[0].second - 420) < 70)
        for (s in all) if (box(s.x, s.y).let { b -> b.inside(Box(0f, 0f, 412f, 892f)) >= 8 && names.none { it.gap(b) < 4 } }) for ((x, y) in set) {
            if (s.value < value(x, y) * 1.13f + 1.5f) continue
            assertTrue("${s.value} at ${s.x} ${s.y}, but ${value(x, y)} at $x $y", set.any { (a, b) -> value(a, b) > value(x, y) && hypot(a - s.x, b - s.y) < 230 })
        }
    }
}
