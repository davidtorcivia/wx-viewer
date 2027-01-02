package zone.disinfo.wx.city.press

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/** Lamps of a house that come on with the day's own sunset: `lampsSet` beside `lamps`. */
class LampHoursTest {
    /** The kit's own list, from its proof/lamps.js. */
    private val told by lazy { JSONObject(checkNotNull(javaClass.getResourceAsStream("/proving-lamps.json")).reader().readText()) }
    private val proving = File("src/androidTest/assets/press/proving.pack").readBytes()

    private fun city(change: JSONObject.() -> Unit): CityNumbers =
        CityPack.open(proving).text(CityNumbers.PART).let(::JSONObject).run { getJSONObject("story").change(); CityNumbers.read(toString()) }

    @Test
    fun theLampsAreAsFarOnAsInTheWebPress() {
        assertEquals("lamps of another pack", CityStore.sha256(proving), told.getString("sha256"))
        val cities = told.getJSONArray("sets").let { l -> List(l.length()) { i -> l.getJSONObject(i).let { s -> city { for (k in s.keys()) put(k, s.get(k)) } } } }
        val inks = told.getJSONArray("inks").let { l -> List(l.length()) { l.getInt(it) } }
        val moments = told.getJSONArray("moments").let { l -> List(l.length()) { l.getJSONObject(it) } }
        assertEquals(160, moments.size)
        for (m in moments) {
            val numbers = cities[m.getInt("i")]
            val sun = DayLight(numbers.city.sunrise, m.getDouble("sunset"))
            val clock = m.getDouble("clock")
            val at = "city ${m.getInt("i")}, sunset ${sun.sunset}, $clock"
            assertEquals(at, m.getDouble("house"), CityLight.lampsBy(CityLight.lampHours(numbers.story.lamps!!, numbers.story.lampsSet, sun), clock), 1e-8)
            val palette = CityMind(numbers, Hours(0.0, listOf(Spell(0.0, Weather.Clear, .5)), listOf(sun)))
                .frame(PressMoment(clock), PressPage(PressLay(824, 1450, 0f, 0f, 2f, 1f), null, null, null, null)).palette
            val row = m.getJSONArray("0")
            for ((n, ink) in inks.withIndex()) for (c in 0..3) assertEquals("$at, ink $ink, number $c", row.getDouble(n * 4 + c), palette[ink * 4 + c].toDouble(), 2e-4)
        }
    }

    @Test
    fun withoutTheWordOrOnThatDayTheHoursAreAsWritten() {
        val times = listOf(20.8, 1.45)
        assertSame(times, CityLight.lampHours(times, null, DayLight(7.0, 17.0)))
        assertSame(times, CityLight.lampHours(times, 20.83, DayLight(7.0, 20.83)))
        assertSame("a sun that does not set has no dusk", times, CityLight.lampHours(times, 20.83, DayLight(2.0, 22.0, ends = false)))
    }

    @Test
    fun whoGetsUpEarlyGoesByTheClock() {
        val moved = CityLight.lampHours(listOf(18.0, 23.0, 4.6, 7.0), 18.0, DayLight(7.0, 20.0))
        assertEquals(listOf(20.0, 23.0, 4.6, 7.0), moved)
        assertTrue("dusk after bedtime", CityLight.lampHours(listOf(18.0, 19.0), 18.0, DayLight(7.0, 20.0)).isEmpty())
    }

    @Test
    fun aSunsetThatIsNoneIsRefused() {
        try {
            city { put("lampsSet", 3) }
            fail("taken")
        } catch (e: PackRefused) {
            assertEquals(Refusal.Table, e.why)
        }
    }
}
