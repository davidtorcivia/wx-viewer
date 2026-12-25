package zone.disinfo.wx.sheet.press

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetWindTest {
    private val land = SheetKit.open(SheetKit.sample()).table

    /** The clock of the rain never stands, never jumps, and a long evening costs no more than a short one. */
    @Test
    fun rainNeverStandsStill() {
        val wind = SheetWind(land)
        var last = wind.rainClock(SheetWind.TM, .5)
        for (i in 1..120_000) {
            val now = wind.rainClock(SheetWind.TM + i / 30.0, .5)
            assertTrue("$i: ${now - last}", now - last in .009..0.035)
            last = now
        }
        // And whoever asks again for the same moment gets the same answer.
        assertEquals(last, wind.rainClock(SheetWind.TM + 4000.0, .5), 1e-9)
    }

    @Test
    fun gustsComeAndGoAndNoneIsLikeTheOther() {
        val wind = SheetWind(land)
        val all = List(200) { wind.gustAt(it) }
        assertTrue(all.zipWithNext().all { (a, b) -> b.at > a.at })
        assertEquals(all.size, all.map { it.strength }.distinct().size)
        for (i in 0..2000) assertTrue(wind.near(SheetWind.TM + i / 2.0).size <= 4)
        assertTrue((0..16_000).map { wind.windAt(200.0, SheetWind.TM + 1000 + it / 40.0) }.let { w -> w.max() > .8 && w.min() < .3 && w.zipWithNext().all { (a, b) -> abs(a - b) < .1 } })
    }

    @Test
    fun aCalmLandHasNoGust() {
        val calm = SheetKit.open(SheetKit.sample { getJSONObject("gust").put("still", 1) }).table
        val wind = SheetWind(calm)
        for (i in 0..1000) assertEquals(.27, wind.windAt(200.0, SheetWind.TM + i), 1e-9)
    }

    @Test
    fun beatsAreAFifteenthOfASecond() {
        assertEquals(SheetWind.TM, SheetWind.beat(SheetWind.TM + .06), 1e-9)
        assertEquals(SheetWind.TM + 1 / 15.0, SheetWind.beat(SheetWind.TM + .067), 1e-9)
    }
}
