package zone.disinfo.wx.ui

import java.time.Instant
import java.util.Locale
import kotlin.math.pow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import zone.disinfo.wx.data.*

class ConditionReadingsTest {
    private val ny = "America/New_York"
    private val place = Place("nyc", "New York", 40.7128, -74.006)
    private val locale = Locale.getDefault()

    @Before fun us() = Locale.setDefault(Locale.US)

    @After fun restore() = Locale.setDefault(locale)

    private fun at(value: String) = Instant.parse(value).toEpochMilli()

    private val noon = at("2026-12-22T17:00:00Z")

    private fun read(
        key: String,
        f: Forecast,
        now: Long = noon,
        selected: Long? = null,
        units: DisplayUnits = Units.IMPERIAL,
        ensemble: List<ChartEnsemblePoint> = emptyList(),
    ) = conditionReadings(f, place, units, selected, ensemble, now).first { it.key == key }

    private fun one(row: WeatherHour) = Forecast(hours = listOf(row.copy(timeMillis = noon)), timeZone = ny)

    @Test
    fun orderAndDisclosuresArePinned() {
        val all = conditionReadings(Forecast(timeZone = ny), place, Units.IMPERIAL, null, emptyList(), noon)
        assertEquals(
            listOf("feels", "dew", "wind", "sky", "rain", "later3", "later12", "sun"),
            all.map { it.key },
        )
        assertEquals(
            listOf("feels", "humidity", "wind", "precip", "sun"),
            all.mapNotNull { it.detail },
        )
    }

    @Test
    fun missingReadingsAreNeverExplainedAsWeather() {
        val empty = Forecast(timeZone = ny)
        for (key in listOf("feels", "dew", "wind", "sky")) {
            val cell = read(key, empty)
            assertEquals(key, "--", cell.value)
            assertTrue("$key: ${cell.sub}", cell.sub.endsWith("ot available."))
            assertNull(key, cell.gauge)
        }
        val hot = read("feels", one(WeatherHour(0, tempF = 91.0, windMph = 5.0)))
        assertEquals("--", hot.value)
        assertEquals("Humidity not available.", hot.sub)
        assertEquals("Wind not available.", read("feels", one(WeatherHour(0, tempF = 30.0))).sub)
    }

    @Test
    fun feelsLikeNeedsOnlyTheInputsThatMatterAtThatTemperature() {
        val mild = read("feels", one(WeatherHour(0, tempF = 68.0)))
        assertEquals("68°", mild.value)
        assertEquals("Same as the air temperature.", mild.sub)
        val cold = read("feels", one(WeatherHour(0, tempF = 24.0, windMph = 5.0)))
        assertEquals("18°", cold.value)
        assertEquals("Wind makes it feel 6° colder than the air.", cold.sub)
    }

    @Test
    fun windNamesItsSourceAndStaysHonestWhenCalm() {
        val windy = read("wind", one(WeatherHour(0, windMph = 12.0, gustMph = 24.0, windFrom = 338.0)))
        assertEquals("12", windy.value)
        assertEquals("mph", windy.unit)
        assertEquals("From the north-northwest, gusts to 24.", windy.sub)
        assertEquals("Direction not available.", read("wind", one(WeatherHour(0, windMph = 12.0))).sub)
        assertEquals("Less than 1 mph.", read("wind", one(WeatherHour(0, windMph = .2, windFrom = 90.0))).sub)
        assertEquals("east-northeast", directionWords(68.0))
        assertEquals("north", directionWords(359.0))
    }

    private val days =
        listOf(
            WeatherDay("2026-12-22", pop = 70.0),
            WeatherDay("2026-12-23", pop = 10.0, nightPop = 5.0),
            WeatherDay("2026-12-24", pop = 0.0, nightPop = 40.0),
        )

    private fun hours(from: Long, count: Int, wet: IntRange = IntRange.EMPTY) =
        (0 until count).map {
            WeatherHour(from + it * WX_HOUR, 50.0, precipIn = if (it in wet) .1 else 0.0)
        }

    @Test
    fun rainFollowsTheWindowBeingLived() {
        val f = Forecast(days = days, hours = hours(noon, 40), timeZone = ny)
        val day = read("rain", f)
        assertEquals("Chance of rain today", day.title)
        assertEquals("70%", day.value)
        assertEquals("The hourly forecast stays dry until 7 PM.", day.sub)
        val evening = read("rain", f, now = at("2026-12-23T02:00:00Z"))
        assertEquals("Chance of rain tonight", evening.title)
        assertEquals("5%", evening.value)
        assertEquals("Probably dry until 7 AM.", evening.sub)
        assertEquals("Chance of rain overnight", read("rain", f, now = at("2026-12-23T07:00:00Z")).title)
        // 9 PM Wednesday, picked on the chart.
        val picked = read("rain", f, selected = at("2026-12-24T02:00:00Z"))
        assertEquals("Chance of rain Wed night", picked.title)
        assertEquals("40%", picked.value)
    }

    @Test
    fun aLowChanceNeverLeadsWhenHoursOfRainAreAhead() {
        val nine = at("2026-12-23T02:00:00Z")
        val wet = read("rain", Forecast(days = days, hours = hours(nine, 12, 1..3), timeZone = ny), nine)
        assertEquals("Rain tonight", wet.title)
        assertEquals("0.30\"", wet.value)
        assertEquals("By 7 AM. The daily forecast gives it only 5%.", wet.sub)
    }

    @Test
    fun anUnknownNightLeadsWithTheHoursNotTheFinishedDay() {
        val nine = at("2026-12-23T02:00:00Z")
        val f = Forecast(days = days.take(1), hours = hours(nine, 4), timeZone = ny)
        // Without tomorrow's row nothing covers tonight, so only this hour is claimed.
        val cell = read("rain", f, nine)
        assertEquals("Rain this hour", cell.title)
        assertEquals("Dry", cell.value)
        assertNull(cell.gauge)
        val g = f.copy(days = days.take(1) + WeatherDay("2026-12-23", pop = 10.0))
        assertEquals("Rain tonight", read("rain", g, nine).title)
        assertEquals("Until 1 AM.", read("rain", g, nine).sub)
    }

    @Test
    fun laterCellsShareOneScaleAndSayWhenTheForecastLeavesTheRange() {
        val f = Forecast(hours = hours(noon, 40), timeZone = ny)
        val runs =
            (0..14).map {
                val h = it * 3
                ChartEnsemblePoint(noon + h * WX_HOUR, 45.0, 45.0 - h / 3.0, null, null, 46.0 + h / 6.0)
            }
        val soon = read("later3", f, ensemble = runs)
        val late = read("later12", f, ensemble = runs)
        assertEquals("At 3 PM. Most model runs are cooler, 44–47°.", soon.sub)
        assertEquals("At 12 AM Wed. Most model runs are cooler, 41–48°.", late.sub)
        assertEquals(soon.gauge!!.from, late.gauge!!.from, 0.0)
        assertEquals(soon.gauge!!.to, late.gauge!!.to, 0.0)
        fun width(g: Gauge) = g.spans.single().let { it.to - it.from }
        assertTrue(width(late.gauge!!) > width(soon.gauge!!) * 2)
    }

    @Test
    fun daylightHandlesSunsetAfterMidnightAndPolarDays() {
        assertEquals(listOf(7L to 16L), daylightSpans(7, 16, 0, 24, true))
        assertEquals(listOf(0L to 1L, 3L to 24L), daylightSpans(3, 1, 0, 24, true))
        assertEquals(listOf(0L to 24L), daylightSpans(null, null, 0, 24, true))
        assertEquals(emptyList<Pair<Long, Long>>(), daylightSpans(null, null, 0, 24, false))
        assertEquals("9 h 15 min of daylight today.", read("sun", Forecast(timeZone = ny)).sub)
    }

    @Test
    fun gaugeLabelsStayInsideAndNeverOverlap() {
        val places = placeLabels(listOf(50f, 0f, 100f, 60f), listOf(20f, 30f, 30f, 10f), 100f, 4f)
        assertEquals(listOf(40f, 0f, 70f, null), places)
    }

    @Test
    fun daylightReadsAgainstBothPapers() {
        fun luminance(c: androidx.compose.ui.graphics.Color): Double {
            fun f(v: Float) = if (v <= .04045f) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
            return .2126 * f(c.red) + .7152 * f(c.green) + .0722 * f(c.blue)
        }
        for (dark in listOf(false, true)) {
            val a = luminance(daylightColor(dark)) + .05
            val b = luminance(wxColors(dark).paper) + .05
            assertTrue("dark=$dark", maxOf(a, b) / minOf(a, b) >= 3.0)
        }
    }
}
