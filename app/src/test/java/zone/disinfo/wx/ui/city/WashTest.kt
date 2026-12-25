package zone.disinfo.wx.ui.city

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.WeatherDay

class WashTest {
    private fun strength(dot: Int) = dot ushr 24
    private fun isGreen(dot: Int) = (dot shr 8 and 255).let { it > (dot shr 16 and 255) && it > (dot and 255) }

    /** Rain begins at 40, and stands between 30 and 90 with its middle at 55. */
    private fun range(night: Boolean) = Wash.range(200, 120, Wash.Pigment.Rain, night) { if (it < 40) null else Wash.Column(30f, 90f, 55f) }

    @Test
    fun theRangeIsGreenAndBeginsWithTheRain() {
        for (night in listOf(false, true)) {
            val dots = range(night)
            for (y in 0 until 120) for (x in 0 until 200) {
                val dot = dots[y * 200 + x]
                if (x < 40 || y < 24 || y > 96) assertEquals(0, strength(dot))
                if (strength(dot) > 0) assertTrue(isGreen(dot))
                if (x in 50..150 && y in 36..84) assertTrue(strength(dot) > 0)
            }
        }
    }

    @Test
    fun thePigmentIsDeepestAroundTheEstimateAndRunsOutAtTheEnd() {
        val dots = range(false)
        fun sum(xs: IntRange, y: Int) = xs.sumOf { strength(dots[y * 200 + it]) }
        assertTrue(sum(60..150, 55) > sum(60..150, 40))
        assertTrue(sum(60..150, 55) > sum(60..150, 78))
        // Single streaks of the brush reach further than others: the whole breadth counts.
        assertTrue((0 until 120).sumOf { sum(196..199, it) } * 4 < (0 until 120).sumOf { sum(100..103, it) })
    }

    @Test
    fun moreRainHangsBroaderAndASurerOneStronger() {
        fun shower(inches: Double, chance: Double) = Wash.shower(100, 70, inches, chance, 7)
        fun covered(dots: IntArray) = dots.count { strength(it) > 0 }
        assertTrue(covered(shower(1.1, 80.0)) > 2 * covered(shower(.1, 80.0)))
        assertTrue(shower(.5, 90.0).sumOf(::strength) > 1.3 * shower(.5, 30.0).sumOf(::strength))
        assertTrue(shower(.5, 90.0).filter { strength(it) > 0 }.all(::isGreen))
        assertEquals(0, covered(shower(0.0, 90.0)))
        assertArrayEquals(shower(.5, 90.0), shower(.5, 90.0))
    }

    @Test
    fun aTotalOfSnowIsBlue() {
        for (night in listOf(false, true)) {
            val dots = Wash.range(200, 120, Wash.Pigment.Snow, night) { Wash.Column(30f, 90f, 55f) }
            assertTrue(strength(dots[60 * 200 + 100]) > 0)
            for (dot in dots) if (strength(dot) > 0) assertTrue((dot and 255) > (dot shr 8 and 255) && (dot shr 8 and 255) > (dot shr 16 and 255))
        }
    }

    @Test
    fun thePictureIsSeenThroughTheRain() {
        val dots = Wash.shower(120, 140, 1.3, 100.0, 3)
        assertTrue(dots.maxOf(::strength) < 215)
        // It is gone before the ground.
        assertEquals(0, dots.drop(120 * 133).sumOf(::strength))
    }

    @Test
    fun onlyRainIsPaintedOnADay() {
        assertNotNull(dayRain(WeatherDay("2026-12-22", highF = 58.0, pop = 80.0, precipIn = .3)))
        // Of a small chance the words say nothing, so the print does not rain either.
        assertNull(dayRain(WeatherDay("2026-12-22", highF = 58.0, pop = 25.0, precipIn = .05, cloud = 30.0)))
        assertNull(dayRain(WeatherDay("2026-12-22", highF = 58.0, pop = 5.0, precipIn = .3)))
        assertNull(dayRain(WeatherDay("2026-12-22", highF = 58.0, pop = 80.0, precipIn = 0.0)))
        assertNull(dayRain(WeatherDay("2026-12-22", highF = 30.0, pop = 80.0, precipIn = .5, snowIn = 5.0, precipType = "snow")))
        assertNull(dayRain(WeatherDay("2026-12-22", highF = 30.0, pop = 80.0, precipIn = .5, precipType = "ice")))
        assertNull(dayRain(WeatherDay("2026-12-22")))
    }
}
