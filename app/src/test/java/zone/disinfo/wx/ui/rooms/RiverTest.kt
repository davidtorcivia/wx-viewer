package zone.disinfo.wx.ui.rooms

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.*

class RiverTest {
    private val zone = "America/New_York"
    private val cycle = EnsembleCycle(Instant.parse("2026-12-22T12:00:00Z").toEpochMilli())
    /** Tuesday 11 AM in New York. */
    private val now = cycle.epoch + 4 * ENSEMBLE_HOUR
    private val imperial = UnitPreferences()
    private val metric = UnitPreferences(TemperatureUnit.C, WindUnit.KMH, PrecipitationUnit.MM, ClockFormat.H24)

    private fun runs(half: Double? = 2.0, last: Int = 60, value: (Int) -> Double): EnsembleData {
        val mean = (0..last step 3).map { h ->
            val v = value(h)
            EnsemblePoint(cycle.epoch + h * ENSEMBLE_HOUR, v, half?.let { v - it }, half?.let { v - it / 2 }, half?.let { v + it / 2 }, half?.let { v + it })
        }
        return EnsembleData(mapOf("Mean" to mean, "RRFS" to mean, "a" to mean.map { it.copy(value = it.value + 1) }), cycle, "refs")
    }

    @Test
    fun snowIsToldWhereSomeIsForecastAndNowhereElse() {
        assertFalse(runs(0.0) { 0.0 }.snowAhead(now))
        assertFalse("too little for a tenth of an inch", runs(0.0) { it * .001 }.copy(series = mapOf("Mean" to runs(0.0) { it * .001 }.mean)).snowAhead(now))
        assertFalse("all of it has fallen", runs(0.0) { if (it < 3) 0.0 else 2.0 }.snowAhead(now))
        assertFalse(EnsembleData(emptyMap(), cycle, "refs").snowAhead(now))
        val snow = runs(1.0) { (it * .1).coerceAtMost(4.0) }
        assertTrue(snow.snowAhead(now))
        assertTrue("one run is enough", runs(0.0) { 0.0 }.let { dry -> dry.copy(series = dry.series + ("b" to snow.mean)) }.snowAhead(now))
        val river = River.of(snow, Subject.Snow, imperial, now)!!
        assertEquals("a total tells its end", river.last, river.rest)
        assertEquals("By Thursday, 5 PM", riverWhen(Subject.Snow, river.rest, now, imperial, zone))
        assertEquals("4.0 in", Subject.Snow.says(river.at(river.last.toFloat())!!.value, imperial))
        assertEquals("10.2 cm", Subject.Snow.says(River.of(snow, Subject.Snow, metric, now)!!.at(54f)!!.value, metric))
    }

    @Test
    fun noWordTellsARange() {
        val river = River.of(runs(9.0) { 50.0 + it }, Subject.Temperature, imperial, now)!!
        val said = (0..river.last).map { riverWhen(Subject.Temperature, it, now, imperial, zone) + " " + Subject.Temperature.says(river.at(it.toFloat())!!.value, imperial) } + riverMarks(now, river.last, imperial, zone).map { it.second }
        for (word in listOf("likely", "sure", "between", "from", "snow")) assertTrue(said.none { it.contains(word, ignoreCase = true) })
        assertEquals("Now 54°", said[0])
    }

    @Test
    fun theHourAtRestIsTheOneThatMatters() {
        assertEquals(0, River.of(runs { 50.0 }, Subject.Temperature, imperial, now)!!.rest)
        val total = River.of(runs(0.0) { it * .01 }, Subject.Rain, imperial, now)!!
        assertEquals(RIVER_HOURS, total.last)
        assertEquals(total.last, total.rest)
        assertEquals("By Thursday, 5 PM", riverWhen(Subject.Rain, total.rest, now, imperial, zone))
        val wettest = River.of(runs(0.0) { if (it == 13 / 3 * 3) .3 else .01 }, Subject.RainBy3, imperial, now)!!
        assertEquals(8, wettest.rest)
        assertEquals("Tuesday, 4 PM to 7 PM", riverWhen(Subject.RainBy3, 8, now, imperial, zone))
        assertEquals("Tuesday, 16:00 to 19:00", riverWhen(Subject.RainBy3, 8, now, metric, zone))
    }

    @Test
    fun banksHoldTheChannelAndTheEstimateIsRead() {
        val river = River.of(runs(4.0) { 50.0 + it }, Subject.Temperature, imperial, now)!!
        val at = river.at(2f)!!
        assertEquals(56.0, at.value, 1e-4)
        assertEquals(52.0, at.low, 1e-4)
        assertEquals(58.0, at.channelHigh, 1e-4)
        assertTrue(river.floor <= river.hours.minOf { it.low } && river.top >= river.hours.maxOf { it.high })
        assertEquals("the run beside the estimate, and not the single model", 1, river.runs.size)
        // Without a range the stream is the estimate alone.
        assertTrue(River.of(runs(null) { 50.0 }, Subject.Temperature, imperial, now)!!.hours.all { it.low == it.value && it.high == it.value })
    }

    @Test
    fun windNamesItsPeakAndDryRainDrawsNoWater() {
        val wind = River.of(runs(0.0) { if (it == 30) 40.0 else 10.0 }, Subject.Wind, imperial, now)!!
        assertEquals(26f, wind.peak!!.hour, 1e-3f)
        assertNull(River.of(runs(0.0) { 10.0 }, Subject.Wind, imperial, now)!!.peak)
        assertTrue(River.of(runs(0.0) { 0.0 }, Subject.Rain, imperial, now)!!.isDry)
        assertFalse(River.of(runs(0.0) { it * .01 }, Subject.Rain, imperial, now)!!.isDry)
        assertNull("a run that is over", River.of(runs(last = 6) { 50.0 }, Subject.Temperature, imperial, now))
    }

    @Test
    fun figuresFollowTheUnits() {
        assertEquals("0.6 in", Subject.Rain.says(.62, imperial))
        assertEquals("0.04 in", Subject.Rain.says(.04, imperial))
        assertEquals("0 in", Subject.Rain.says(.001, imperial))
        assertEquals("0.25 in", Subject.RainBy3.says(.25, imperial))
        assertEquals("15 mm", Subject.Rain.says(15.2, metric))
        assertEquals("19 km/h", Subject.Wind.says(19.0, metric))
    }

    @Test
    fun theHoursUnderTheRiverAreMidnightsAndNoons() =
        assertEquals(listOf(0 to "Now", 13 to "12 AM", 25 to "Wed noon", 37 to "12 AM", 49 to "Thu noon"), riverMarks(now, 54, imperial, zone))

    @Test
    fun whatIsMissingIsSaid() {
        fun says(station: Boolean = true, forecast: Boolean = true, loaded: Boolean = false, building: Boolean = false, failed: Boolean = false, saved: String = "") = riverState(station, forecast, loaded, building, failed, saved)
        assertEquals("No station for this place yet", says(station = false, forecast = false))
        assertEquals("No station near this place", says(station = false))
        assertEquals("Loading the forecast", says())
        assertEquals("Preparing this run", says(building = true))
        assertEquals("No forecast data", says(failed = true))
        assertNull(says(loaded = true))
        assertEquals("Saved 3 h ago", says(loaded = true, saved = "Saved 3 h ago · 06Z run, Dec 22"))
    }

    @Test
    fun aFingerFindsTheHourUnderIt() {
        for (width in listOf(320f, 412f, 900f)) for (letters in listOf(1f, 1.4f)) RiverAxis(width, 54, letters).let { axis ->
            for (h in 0..54) assertEquals(h, axis.hour(axis.x(h.toFloat())))
            assertTrue(axis.x(54f) < width - 40)
            assertEquals(0, axis.hour(-5f))
        }
    }

    @Test
    fun fourWordsStandInTheFootOfEveryPhone() {
        for (room in listOf(290f, 320f, 412f, 900f)) for (size in listOf(14f, 16.5f, 26f)) {
            val spots = roomSpots(room, 24f) { it.length * size * .52f }
            assertEquals(listOf("Weather", "Radar", "Plumes", "Alerts"), spots.map { it.word })
            for (spot in spots) {
                assertTrue("$room $size ${spot.word}", spot.from >= 0 && spot.from + spot.width <= room + .1f)
                assertTrue(spot.x + spot.word.length * size * .52f <= room + 1)
            }
            for ((a, b) in spots.zipWithNext()) if (a.row == b.row) assertTrue(a.from + a.width <= b.from + .1f)
        }
        assertNotNull(roomSpots(320f, 24f) { 100f }.last { it.row == 1 })
    }

    @Test
    fun theShoreOfTheRainRunsThroughEveryValueAndNeverFallsBack() {
        val points = listOf(0f to 100f, 10f to 100f, 20f to 60f, 30f to 55f, 40f to 55f).map { (x, y) -> androidx.compose.ui.geometry.Offset(x, y) }
        for (p in points) assertEquals(p.y, heightAt(points, p.x), .01f)
        val all = (0..80).map { heightAt(points, it / 2f) }
        for ((a, b) in all.zipWithNext()) assertTrue(b <= a + .001f)
    }
}
