package zone.disinfo.wx.ui

import androidx.compose.ui.graphics.Color
import java.time.Instant
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.Units
import zone.disinfo.wx.data.WeatherHour

class WebChartReadingsTest {
    private val rain = WeatherHour(0, tempF = 60.0, precipIn = .2, snowIn = 0.0, snowy = false)
    private val snow = WeatherHour(1, tempF = 28.0, precipIn = .1, snowIn = 1.1, snowy = true)
    private val dry = WeatherHour(2, tempF = 50.0, precipIn = 0.0, snowy = false)

    private fun reading(readings: List<DialReading>, label: String) =
        readings.single { it.label == label }

    @Test
    fun dialShowsSnowDepthAndKeepsItApartFromWater() {
        val past = listOf(WeatherHour(-9, tempF = 45.0, precipIn = .3))
        val readings = dialReadings(past, listOf(snow, snow, rain), Units.IMPERIAL)
        assertEquals(DialReading("snow", "—", "2.2\""), reading(readings, "snow"))
        assertEquals(DialReading("precip", "0.30\"", "0.40\""), reading(readings, "precip"))
        assertEquals("5.6 cm", reading(dialReadings(past, listOf(snow, snow), Units.METRIC), "snow").next)
    }

    @Test
    fun dialNeverTurnsMissingDepthIntoZeroSnow() {
        val readings = dialReadings(emptyList(), listOf(snow.copy(snowIn = null)), Units.IMPERIAL)
        assertEquals("—", reading(readings, "snow").next)
        assertEquals("0.10\"", reading(readings, "precip").next)
        assertEquals("—", reading(readings, "precip").past)
        assertEquals("—", reading(readings, "low").past)
    }

    @Test
    fun dialSaysRainOnlyWhenNothingFellNearFreezing() {
        val mild = WeatherHour(-9, tempF = 45.0, precipIn = .3)
        assertEquals(
            listOf("rain", "low", "high"),
            dialReadings(listOf(mild), listOf(dry), Units.IMPERIAL).map { it.label },
        )
        assertEquals("Dry", reading(dialReadings(listOf(mild), listOf(dry), Units.IMPERIAL), "rain").next)
        assertEquals(
            listOf("precip", "low", "high"),
            dialReadings(listOf(mild.copy(tempF = 30.0)), listOf(dry), Units.IMPERIAL).map { it.label },
        )
        assertEquals(
            "—",
            reading(dialReadings(listOf(mild), listOf(WeatherHour(3)), Units.IMPERIAL), "rain").next,
        )
    }

    @Test
    fun hourAmountNamesItsKind() {
        assertEquals("0.20\" rain", hourPrecip(rain, Units.IMPERIAL))
        assertEquals("1.1\" snow", hourPrecip(snow, Units.IMPERIAL))
        assertEquals("0.10\" melted snow", hourPrecip(snow.copy(snowIn = null), Units.IMPERIAL))
        assertEquals("Dry", hourPrecip(dry, Units.IMPERIAL))
        assertEquals("--", hourPrecip(WeatherHour(3), Units.IMPERIAL))
    }

    @Test
    fun laneUsesOneUnitForEveryBar() {
        val all = precipLane(listOf(snow, dry), Units.METRIC)
        assertTrue(all.depth)
        assertEquals("cm", all.unit)
        assertEquals(2.794, all.amount(snow)!!, 1e-6)
        assertEquals(3.0, all.top, 1e-9)

        val mixed = precipLane(listOf(rain, snow, dry), Units.IMPERIAL)
        assertTrue(mixed.hasRain && mixed.hasSnow)
        assertFalse(mixed.depth)
        assertEquals(.1, mixed.amount(snow)!!, 1e-9)
        assertEquals(null, mixed.amount(dry))
        assertEquals(.2, mixed.top, 1e-9)
        assertFalse(precipLane(listOf(WeatherHour(3)), Units.IMPERIAL).known)
    }

    @Test
    fun nightsAreClippedToTheChart() {
        val place = Place("nyc", "New York", 40.7, -74.0)
        val noon = Instant.parse("2026-05-12T17:00:00Z").toEpochMilli()
        val nights = nightSpans(noon, noon + 48 * WX_HOUR, place)
        assertEquals(2, nights.size)
        assertTrue(nights.all { (it.last - it.first) / WX_HOUR in 9..10 })
        assertTrue(nightSpans(noon, noon + WX_HOUR, place).isEmpty())
        val midnight = noon + 11 * WX_HOUR
        assertEquals(listOf(midnight..midnight + WX_HOUR), nightSpans(midnight, midnight + WX_HOUR, place))
    }

    @Test
    fun dialTableMovesOutOnceItWouldTouchTheBand() {
        assertTrue(fitsDial(150.0, 110.0, -10.0, 6.0))
        assertFalse(fitsDial(260.0, 200.0, -10.0, 6.0))
        // The band starts closer in on the right of the top than on the left.
        assertTrue(fitsDial(2.0, 2.0, -100.0, -60.0))
        assertFalse(fitsDial(2.0, 2.0, 100.0, -60.0))
    }

    private fun luminance(c: Color): Double {
        fun f(v: Float) = if (v <= .04045f) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
        return .2126 * f(c.red) + .7152 * f(c.green) + .0722 * f(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + .05) / (minOf(x, y) + .05)
    }

    @Test
    fun windArrowsAndTheTemperatureLineStandOutInBothThemes() {
        for (dark in listOf(false, true)) {
            val colors = wxColors(dark)
            val plates = dialPlates(dark)
            for (plate in listOf(plates.sky, plates.cloud))
                assertTrue("day $dark", contrast(colors.wind, plate) >= 3)
            for (plate in listOf(plates.night, plates.cloudNight))
                assertTrue("night $dark", contrast(if (dark) colors.wind else colors.paper, plate) >= 3)
            for (temp in -20..115)
                assertTrue(
                    "$temp $dark ${contrast(webLineColor(temp.toDouble(), dark), colors.paper)}",
                    contrast(webLineColor(temp.toDouble(), dark), colors.paper) >= 3,
                )
        }
    }
}
