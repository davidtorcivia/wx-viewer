package zone.disinfo.wx.sheet

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.MoonNight
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.city.press.Wish

/** What a sheet is told of the hours of the page. */
class SheetHoursTest {
    private fun hours(vararg of: Pair<Int, HourSky>, start: Double = 0.0, day: Int? = 200, light: DayLight = DayLight(6.0, 20.0)) =
        Hours.of(start, of.flatMap { (n, sky) -> List(n) { sky } }, listOf(light), listOf(MoonNight(.5, 20.0, 30.0)), day = day)

    private val clear = HourSky(Weather.Clear, 0.0, 5.0, 70.0)
    private val storm = HourSky(Weather.Thunder, .8, 25.0, 70.0)

    @Test
    fun theSunRisesStandsHighestAndSets() {
        val s = SheetHours(hours(24 to clear), 40.0)
        val all = (0 until 92).map { s.state(it / 4f) }
        assertEquals(13f, all.maxBy { it.sun }.clock, .3f)
        // 90 less the latitude and the tilt of the 19th of July.
        assertEquals(70.6f, all.maxOf { it.sun }, .6f)
        for (a in all) {
            assertEquals("side of noon at ${a.clock}", a.clock >= 1 && a.clock < 13, a.isMorning)
            assertEquals("day at ${a.clock}", a.clock in 6f..20f, a.day != null)
            assertTrue("no moon by day at ${a.clock}", a.moon == null || a.clock <= 6 || a.clock >= 20)
        }
        assertEquals(.5f, checkNotNull(s.state(13f).day), .01f)
        val moon = checkNotNull(s.state(1f).moon)
        assertEquals(.5f, moon.way, .01f)
        assertEquals("a full moon", 1f, moon.lit, .01f)
    }

    /** Fairbanks in June: the sun stands highest at two and sets at 48 minutes past midnight. */
    @Test
    fun theSunOfTheFarNorthSetsAfterMidnight() {
        val s = SheetHours(hours(48 to clear, day = 172, light = DayLight(2.95, 24.8)), 64.84)
        assertEquals(13.9f, (0..24 * 60).map { s.state(it / 60f) }.maxBy { it.sun }.clock, .1f)
        assertTrue("${s.state(.5f).day}", checkNotNull(s.state(.5f).day) > .95f)
        assertNull(s.state(1.9f).day)
        assertFalse("half past midnight is evening", s.state(.5f).isMorning)
        var before = s.state(23f)
        for (m in 23 * 60 + 1..25 * 60 - 15) {
            val now = s.state(m / 60f)
            assertTrue("sun at ${m / 60f}", abs(now.sun - before.sun) < .1f)
            assertEquals("way at ${m / 60f}", checkNotNull(before.day), checkNotNull(now.day), .001f)
            before = now
        }
        val endless = SheetHours(hours(24 to clear, day = 172, light = DayLight.always(14.5)), 71.29)
        for (h in 0..23) assertNotNull("at $h", endless.state(h.toFloat()).day)
        assertEquals(14.5f, (0..23 * 60).map { endless.state(it / 60f) }.maxBy { it.sun }.clock, .1f)
    }

    /** Not even when the strip is slid: from one minute to the next nothing makes a step. */
    @Test
    fun theLightMovesWithoutAStep() {
        val s = SheetHours(
            hours(
                4 to clear, 3 to HourSky(Weather.Overcast, .7, 8.0, 50.0), 4 to HourSky(Weather.Rain, .5, 12.0, 45.0), 3 to storm, 2 to HourSky(Weather.Few, .4, 5.0, 60.0), 5 to HourSky(Weather.Snow, .6, 9.0, 28.0),
                6 to HourSky(Weather.Snowy, .3, 5.0, 25.0), 9 to HourSky(Weather.Fog, .6, 2.0, 40.0), start = 7.0,
            ),
            40.0,
        )
        var before = s.state(0f)
        for (m in 1..35 * 60) {
            val now = s.state(m / 60f)
            for ((name, of) in listOf<Pair<String, (SheetState) -> Float>>("cloud" to { it.cloud }, "storm" to { it.storm }, "rain" to { it.rain }, "snow" to { it.snow }, "white" to { it.white }, "fog" to { it.fog }, "wind" to { it.wind }, "wet" to { it.wet })) {
                assertTrue("$name from ${of(before)} to ${of(now)} at ${m / 60f}", abs(of(now) - of(before)) <= .0171f)
                assertTrue("$name ${of(now)}", of(now) in 0f..1f)
            }
            assertTrue("sun at ${m / 60f}", abs(now.sun - before.sun) < .3f)
            before = now
        }
    }

    @Test
    fun aStormComesGoesAndIsRemembered() {
        val s = SheetHours(hours(4 to clear, 3 to storm, 17 to clear), 40.0)
        assertEquals(SheetState.NEVER, s.state(2f).after)
        assertNull(s.state(3.3f).since)
        val comes = s.state(3.5f)
        assertEquals(.5f, comes.storm, .001f)
        assertFalse(comes.stormGoes)
        assertEquals(.06f, checkNotNull(comes.since), .001f)
        assertNull(comes.after)
        assertEquals(1.56f, checkNotNull(s.state(5f).since), .001f)
        assertTrue("it goes", s.state(6.2f).stormGoes)
        // Gone when it is less than .7, going.
        assertNotNull(s.state(6.29f).since)
        assertNull(s.state(6.31f).since)
        assertEquals(.7f, checkNotNull(s.state(7f).after), .001f)
        assertEquals("half a day later nobody speaks of it", SheetState.NEVER, s.state(20f).after)
        assertEquals("one that was there before the first hour", 1f, checkNotNull(SheetHours(hours(3 to storm, 5 to clear), 40.0).state(0f).since), .001f)
    }

    @Test
    fun snowLiesUntilItIsSaidThatItDoesNot() {
        val grey = HourSky(Weather.Overcast, .8, 5.0, 28.0)
        val s = SheetHours(hours(3 to grey, 3 to HourSky(Weather.Snow, .5, 8.0, 27.0), 4 to grey, 3 to HourSky(Weather.Snowy, .2, 5.0, 25.0), 5 to clear), 40.0)
        assertEquals(0f, s.state(1f).white, 0f)
        for (h in 3..12) assertEquals("at $h", 1f, s.state(h.toFloat()).white, 0f)
        assertEquals(0f, s.state(13f).white, 0f)
        assertTrue(s.state(12.5f).whiteGoes)
        assertFalse(s.state(2.5f).whiteGoes)
        assertTrue("it falls only while it is told", s.state(4f).snow > .3f && s.state(8f).snow == 0f)
    }

    @Test
    fun monthsAreThoseOfTheNorth() {
        assertEquals(7, SheetHours(hours(24 to clear, day = 200), 40.0).state(0f).month)
        assertEquals(1, SheetHours(hours(24 to clear, day = 200), -34.0).state(0f).month)
        val turn = SheetHours(hours(48 to clear, day = 31), 40.0)
        assertEquals(listOf(1, 1, 2, 2), listOf(0f, 23.9f, 24f, 47f).map { turn.state(it).month })
        assertEquals("and the year begins again", 1, SheetHours(hours(48 to clear, day = 366), 40.0).state(30f).month)
        assertTrue("in the south it is winter then", SheetHours(hours(24 to clear, day = 200), -34.0).state(13f).sun < 40)
    }

    /** The press lays its picture anew for another hour, and the inks stay as long as they are asked with the same. */
    @Test
    fun theSameHourIsTheSame() {
        val s = SheetHours(hours(4 to clear, 3 to storm, 17 to clear), 40.0)
        for (h in listOf(0f, 3.4f, 5.25f, 11f)) assertEquals(s.state(h), s.state(h))
        assertEquals("beyond the end is the end", s.state(23f), s.state(40f))
    }

    @Test
    fun aChosenWeatherHasItsOwnClock() {
        val s = SheetHours(hours(24 to clear), 40.0)
        val rain = s.state(2f, Wish(Weather.Rain, 12.0, .7))
        assertEquals(12f, rain.clock, 0f)
        assertTrue(rain.sun > 50 && rain.rain > .3f && rain.moon == null)
        assertEquals("the hour does not matter", rain.rain, s.state(9f, Wish(Weather.Rain, 12.0, .7)).rain, 0f)
        assertEquals(1f, s.state(2f, Wish(Weather.Thunder, 15.0, .7)).storm, 0f)
        assertNotNull(s.state(2f, Wish(Weather.Thunder, 15.0, .7)).since)
        assertEquals(1f, s.state(2f, Wish(Weather.Snow, 12.0, .7)).white, 0f)
        for (w in Weather.entries) s.state(0f, Wish(w, 3.0))
    }

    /** An example has no end, and nobody knows its day. */
    @Test
    fun hoursWithoutAnEndOrADay() {
        val s = SheetHours(Hours(12.0, listOf(zone.disinfo.wx.city.press.Spell(0.0, Weather.Fog, .5)), listOf(DayLight(6.0, 18.0))), 0.0)
        assertTrue(s.state(300f).fog > .3f)
        assertEquals(6, s.state(0f).month)
    }

    /** The days are not its business: it asks of each hour of the axis, and says no where nobody answers. */
    @Test
    fun aKeptHourIsToldAsSuch() {
        val h = hours(48 to clear)
        val asked = ArrayList<Double>()
        val s = SheetHours(h, 40.0) { asked += it; it in 12.0..20.5 }
        assertEquals(listOf(false, true, true, false, false), listOf(11.9f, 12f, 20.5f, 20.6f, 36f).map { s.state(it).dress })
        assertEquals(36.0, asked.last(), 0.0)
        assertFalse("a chosen weather is of no day", s.state(14f, Wish(Weather.Rain, 14.0)).dress)
        for (q in 0..40) {
            val plain = SheetHours(h, 40.0).state(q / 2f)
            assertFalse(plain.dress)
            assertEquals("nothing else is other", plain, s.state(q / 2f).copy(dress = false))
        }
    }
}
