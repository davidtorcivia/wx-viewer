package zone.disinfo.wx.map.words

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.map.paint.PaintLevels
import zone.disinfo.wx.map.paint.PaintScan
import zone.disinfo.wx.map.paint.PaintTimeline
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarPixels

class PaintedRainTest {
    private val bounds = RadarBounds(-85.5, 32.8, -83.3, 34.8)
    private val w = 220
    private val h = 200

    /** Very heavy rain west of [edge] degrees; no radar in the south. It travels east. */
    private fun scan(id: String, time: Long, edge: Double, snow: Boolean = false): PaintScan {
        val rain = ByteArray(w * h * 3)
        val flow = ByteArray(w * h * 3)
        for (j in 0 until h) for (i in 0 until w) {
            val lon = -85.5 + (i + .5) * .01
            val o = (j * w + i) * 3
            val dbz = (48 - (lon - edge) * 480).coerceIn(-32.0, 50.0)
            rain[o] = if (j > 180) 255.toByte() else ((dbz + 32) * 2).toInt().toByte()
            rain[o + 1] = if (snow) 255.toByte() else 0
            // Two cells in two minutes, an eighth of a cell to a step.
            flow[o] = (128 + 16).toByte()
            flow[o + 1] = 128.toByte()
        }
        return PaintScan(id, time, RadarPixels(w, h, 3, rain, bounds), RadarPixels(w, h, 3, flow, bounds))
    }

    private val t0 = storm("8:20") / 1000

    @Test
    fun wordsReadWhatIsPainted() {
        val r = PaintedRain(PaintTimeline(listOf(scan("a", t0 - 120, -84.62), scan("b", t0, -84.60))))
        assertEquals(storm("8:20"), r.lastScan)
        assertEquals(storm("9:20"), r.until)
        val lat = 33.785
        assertTrue(r.strength(World.x(-84.7), World.y(lat), r.lastScan) >= 4)
        assertEquals(0f, r.strength(World.x(-84.0), World.y(lat), r.lastScan))
        // No radar is not dry, nor is the time after the hour.
        assertTrue(r.strength(World.x(-84.7), World.y(32.9), r.lastScan).isNaN())
        assertTrue(r.strength(World.x(-84.7), World.y(lat), r.until + 60_000).isNaN())
        // .45 mm/h are 17.5 dBZ: .064 degrees ahead of the edge, a hundredth of a degree a minute.
        val due = storm("8:20") + ((World.lon(PLACE_X) + 84.60 - (48 - 17.5) / 480) / .01 * 60_000).toLong()
        val h =
            HeadlineTeller()
                .tell(
                    RainStory.of(r, PLACE_X, PLACE_Y),
                    Occasion("Atlanta", PlaceClock(ATLANTA), storm("8:20"), storm("8:20")),
                )
        assertEquals(0, h.change!!.from)
        assertEquals(h.spoken, due.toDouble(), h.change!!.at.toDouble(), 100_000.0)
        val plan =
            LinesPlanner()
                .plan(
                    LinesRequest(
                        r, CITY, storm("8:20"), PlaceClock(ATLANTA), Surroundings(), JvmMeasure,
                    )
                )
        assertEquals(4, plan.step)
        for (l in plan.lines) {
            val minutes = (l.at - r.lastScan) / 60_000.0
            for (i in l.x.indices)
                assertEquals(-84.60 + (48 - 45.4) / 480 + .01 * minutes, World.lon(l.x[i]), .02)
        }
    }

    /** The front goes over the person's place: while it does, no line and no time may lie on the ring there. */
    @Test
    fun noLineCrossesTheMarkOfThePlace() {
        val r = PaintedRain(PaintTimeline(listOf(scan("a", t0 - 120, -84.62), scan("b", t0, -84.60))))
        val mark = LandBox(PLACE_X, PLACE_Y, -14f, -14f, 14f, 14f)
        val around = Surroundings(names = listOf(mark))
        val box = mark.on(CITY)
        var near = 0
        var plan = LinesPlan.NONE
        val stage = WordsStage()
        for (minute in 0..50 step 2) {
            val shown = storm("8:20") + minute * 60_000L
            plan = LinesPlanner().plan(LinesRequest(r, CITY, shown, PlaceClock(ATLANTA), around, JvmMeasure), plan)
            stage.take(plan)
            val f = stage.frame(CITY, shown, around, RainInks(), minute * 10_000L, true)
            for (b in f.times) assertTrue("$b in minute $minute", b.right < box.left || b.left > box.right || b.bottom < box.top || b.top > box.bottom)
            for (c in f.cuts) for (i in 0 until c.count * Cuts.CORNERS) {
                val x = c.outline[2 * i]
                val y = c.outline[2 * i + 1]
                if (x in box.left - 30..box.right + 30) near++
                // Two dp are the softness of the brush.
                assertTrue("a line at $x, $y in minute $minute", x < box.left + 2 || x > box.right - 2 || y < box.top + 2 || y > box.bottom - 2)
            }
        }
        assertTrue("lines did pass near it", near > 20)
    }

    @Test
    fun withoutMotionNothingIsToldOfTheHourToCome() {
        val s = scan("b", t0, -84.60)
        val r = PaintedRain(PaintTimeline(listOf(PaintScan("b", t0, s.wide))))
        assertEquals(r.lastScan, r.until)
        assertTrue(r.strength(World.x(-84.7), World.y(33.785), r.lastScan) >= 4)
        assertTrue(r.strength(World.x(-84.7), World.y(33.785), r.lastScan + 60_000).isNaN())
    }

    @Test
    fun levelsAreTheServersRates() {
        for (n in 0..5) assertEquals(PaintLevels.rain[n].toDouble(), PaintedRain.dbz(n.toFloat()).coerceAtLeast(1.5), .01)
        assertEquals(25.4, PaintedRain.rate(45.5, PrecipKind.RAIN), .9)
        assertEquals(1.0, PaintedRain.rate(21.76, PrecipKind.SNOW), .01)
        val snow = PaintedRain(PaintTimeline(listOf(scan("s", t0, -84.6, snow = true))))
        assertEquals(PrecipKind.SNOW, snow.kind(World.x(-84.7), World.y(33.8), snow.lastScan))
        val sleet =
            PaintedRain(PaintTimeline(listOf(scan("s", t0, -84.6)))) { _, _, _ -> PrecipKind.SLEET }
        assertEquals(PrecipKind.SLEET, sleet.kind(World.x(-84.7), World.y(33.8), sleet.lastScan))
    }

    @Test
    fun aSpotIsReadFromThePaint() {
        val r = PaintedRain(PaintTimeline(listOf(scan("b", t0, -84.60))))
        fun at(lon: Double, lat: Double = 33.8, warning: String? = null) =
            SpotWords.of(r, Touched(World.x(lon), World.y(lat), warning), r.lastScan)
        assertEquals("Very heavy rain", at(-84.7).first)
        // What falls and what is warned of, and nothing else: no temperature.
        val warned = at(-84.0, warning = "Flood Warning until 9:15 AM")
        assertEquals("Dry" to "Flood Warning until 9:15 AM", warned.first to warned.second)
        assertEquals("Dry. Flood Warning until 9:15 AM", warned.spoken)
        // Ground that was not fetched is neither dry nor without radar; no scan at all is no radar.
        assertEquals("Radar on its way", at(-70.0, 45.0).first)
        assertEquals("No radar", SpotWords.of(null, Touched(.2, .4), r.lastScan).first)
        // The palest wash can be seen before the alerts would call it rain.
        fun words(strength: Double) = SpotWords.of(InventedRain { _, _, _ -> strength }, Touched(PLACE_X, PLACE_Y), storm("8:00")).first
        assertEquals(listOf("Dry", "Almost dry", "Light rain", "Rain", "Heavy rain", "Very heavy rain"), listOf(.3, .8, 1.2, 2.2, 3.9, 4.7).map(::words))
        // Snow and ice show their colour sooner, from a quarter of the first level on, and are not dry there.
        for (kind in listOf(PrecipKind.SNOW, PrecipKind.SLEET, PrecipKind.FREEZING_RAIN)) {
            fun light(level: Float): String {
                val falls = RainSteps.strength(PaintedRain.rate(PaintedRain.dbz(level), kind), kind).toDouble()
                return SpotWords.of(InventedRain(kind = kind) { _, _, _ -> falls }, Touched(PLACE_X, PLACE_Y), storm("8:00")).first
            }
            assertEquals("$kind", listOf("Dry", "Almost dry", "Almost dry"), listOf(.05f, .3f, .5f).map(::light))
        }
        // Never wider than the glass, however large the type.
        val long = SpotWords("Very heavy rain", "Hurricane Force Wind Warning until Wed 10:15 AM", 4, PrecipKind.RAIN)
        for ((w, h) in listOf(320f to 480f, 412f to 725f, 780f to 360f)) {
            for (large in listOf(1f, 1.3f, 1.6f)) assertTrue(2 * long.figure(large, w, h, JvmMeasure).halfWidth <= w - 31)
            // In usual type even this one covers no more than a twentieth of a phone held upright.
            val f = long.figure(1f, w, h, JvmMeasure)
            assertTrue("${f.box(0f, 0f).area / w / h}", h < 700 || f.box(0f, 0f).area <= .05f * w * h)
        }
    }
}
