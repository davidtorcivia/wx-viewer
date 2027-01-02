package zone.disinfo.wx.wallpaper

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.Weather

/** The two colours that the wallpaper has before its first picture is there. */
class FallbackSkyTest {
    private fun sky(light: DayLight, clock: Double) = fallbackSkyColors(Hours.of(clock, List(3) { HourSky(Weather.Clear) }, listOf(light)))

    @Test
    fun theyAreThoseOfTheHour() {
        val day = DayLight(6.0, 18.0)
        val (night, twilight, noon) = listOf(2.0, 18.5, 12.0).map { sky(day, it) }
        assertFalse(night.contentEquals(twilight) || twilight.contentEquals(noon) || noon.contentEquals(night))
        val fairbanks = DayLight(2.95, 24.8)
        assertArrayEquals("half past midnight, before the sun is down", twilight, sky(fairbanks, .5), 0f)
        assertArrayEquals(noon, sky(fairbanks, 20.0), 0f)
        assertArrayEquals("a midnight in Utqiagvik", noon, sky(DayLight.always(14.5), 0.0), 0f)
        assertArrayEquals(night, sky(DayLight.never(13.4), 0.0), 0f)
    }
}
