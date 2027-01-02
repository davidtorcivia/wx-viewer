package zone.disinfo.wx.city.press

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore

/** The hours of lamps on days with another sun than the city was drawn for. */
class LampHoursTest {
    /** The kit's own list, from its proof/lamps.js. */
    private val told by lazy { JSONObject(checkNotNull(javaClass.getResourceAsStream("/proving-lamps.json")).reader().readText()) }
    private val proving = File("src/androidTest/assets/press/proving.pack").readBytes()

    private fun city(all: JSONObject.() -> Unit = {}, story: JSONObject.() -> Unit): CityNumbers =
        CityPack.open(proving).text(CityNumbers.PART).let(::JSONObject).run { all(); getJSONObject("story").story(); CityNumbers.read(toString()) }

    private class Moment(val at: String, val city: Int, val sun: DayLight, val clock: Double, val house: Double, val inks: List<Double>)

    private val moments by lazy {
        val own = city {}.city
        val suns = told.getJSONArray("suns").let { l -> List(l.length()) { i -> l.optJSONArray(i)?.let { DayLight(it.getDouble(0), it.getDouble(1)) } ?: DayLight(own.sunrise, own.sunset) } }
        told.getJSONArray("moments").let { l ->
            List(l.length()) { n ->
                l.getJSONObject(n).let { m ->
                    val sun = suns[m.getInt("sun")]
                    val at = "city ${m.getInt("i")}, sun ${sun.sunrise} to ${sun.sunset}, ${m.getDouble("clock")}"
                    Moment(at, m.getInt("i"), sun, m.getDouble("clock"), m.getDouble("house"), m.getJSONArray("0").let { r -> List(r.length()) { r.getDouble(it) } })
                }
            }
        }
    }
    private val sets by lazy { told.getJSONArray("sets").let { l -> List(l.length()) { l.getJSONObject(it) } } }

    private fun frame(numbers: CityNumbers, m: Moment) = CityMind(numbers, Hours(0.0, listOf(Spell(0.0, Weather.Clear, .5)), listOf(m.sun)))
        .frame(PressMoment(m.clock), PressPage(PressLay(824, 1450, 0f, 0f, 2f, 1f), null, null, null, null))

    @Test
    fun theLampsOfTheHouseAreAsFarOnAsInTheWebPress() {
        assertEquals("lamps of another pack", CityStore.sha256(proving), told.getString("sha256"))
        val cities = sets.map { s -> city { for (k in s.keys()) put(k, s.get(k)) } }
        val inks = told.getJSONArray("inks").let { l -> List(l.length()) { l.getInt(it) } }
        assertEquals(264, moments.size)
        for (m in moments) {
            val numbers = cities[m.city]
            assertEquals(m.at, m.house, CityLight.lampsBy(CityLight.lampHours(numbers.story.lamps!!, numbers.city, m.sun, numbers.story.lampsSet, numbers.story.lampsAreFixed), m.clock), 1e-8)
            val palette = frame(numbers, m).palette
            for ((n, ink) in inks.withIndex()) for (c in 0..3) assertEquals("${m.at}, ink $ink, number $c", m.inks[n * 4 + c], palette[ink * 4 + c].toDouble(), 2e-4)
        }
    }

    /** A lamp with `hours` of its own keeps the same rule, and `fixed` is its word. */
    @Test
    fun soIsASingleLamp() {
        val cities = sets.map { s ->
            city({
                val lamp = JSONObject("""{"x":200,"y":400,"r":10,"pool":[50,20,0.5]}""").put("hours", s.getJSONArray("lamps"))
                if (s.has("lampsFixed")) lamp.put("fixed", 1)
                put("lamps", JSONArray().put(lamp))
            }) { put("lamps", JSONArray("[0,24]")); put("lampsFixed", 1); if (s.has("lampsSet")) put("lampsSet", s.get("lampsSet")) }
        }
        var seen = 0
        // Around midnight the lamps of this house, 0 to 24, are not wholly on.
        for (m in moments) if (m.clock in 2.0..22.0) {
            val lp = frame(cities[m.city], m).lp
            assertEquals(m.at, m.house, lp[3].toDouble(), 1e-5)
            if (m.house > 0) seen++
        }
        assertTrue("$seen", seen > 40)
    }

    @Test
    fun onItsOwnDayOrWhereTheyAreFixedTheHoursAreAsWritten() {
        val own = city {}.city
        val times = listOf(17.9, 1.45)
        assertSame(times, CityLight.lampHours(times, own, DayLight(own.sunrise, own.sunset), null, false))
        assertSame(times, CityLight.lampHours(times, own, DayLight(8.1, 16.6), null, true))
        assertSame("a sun that does not set has no dusk", times, CityLight.lampHours(times, own, DayLight.always(13.0), null, false))
    }

    @Test
    fun whoGetsUpEarlyOrGoesToBedGoesByTheClock() {
        val own = city {}.city
        val moved = CityLight.lampHours(listOf(18.0, 23.0, 4.5, 7.0, 6.0, 22.5), own, DayLight(own.sunrise + .5, own.sunset + 2), null, false)
        assertEquals(listOf(20.0, 23.0, 4.5, 7.5, 6.0, 22.5), moved)
        assertTrue("dusk after bedtime", CityLight.lampHours(listOf(18.0, 19.0), own, DayLight(own.sunrise, own.sunset + 2), null, false).isEmpty())
    }

    /** What stands on the glass before the first print is a finished picture of the city's own day. It is found by the lamps as they burn today, so no window goes out or on when the print comes. */
    @Test
    fun theFirstPictureHasTheLampsOfThePage() {
        for (name in listOf("atl", "dc", "door", "miami", "denver")) {
            val pack = File("src/main/assets/cities/$name.pack").readBytes().let { CityPack.open(it, CityStore.sha256(it)) }
            val numbers = CityNumbers.of(pack)
            val own = numbers.example()
            val names = ArrayList<Wish>()
            pack.pictures("looks") { about, _ ->
                val weather = Weather.entries.first { it.name.lowercase() == about.name.substringBefore('@') }
                names += Wish(weather, about.name.substringAfter('@').toDouble(), .7)
            }
            val by = CityLight(numbers)
            val lights = names.map { by.at(own, 0.0, it) }
            val looks = FinishedLooks(List(lights.size) { Pixels(1, 1, IntArray(1)) }, lights)
            // The shortest day, for all of them about the same.
            val winter = Hours(0.0, listOf(Spell(0.0, Weather.Clear, .7)), listOf(DayLight(7.4, 16.8)))
            fun off(clock: Double, lamps: Double? = null): Double {
                val page = by.at(winter, clock)
                val (i, j, t) = looks.nearest(page)
                return kotlin.math.abs(lights[i].house * (1 - t) + lights[j].house * t - (lamps ?: page.house))
            }
            // Full night, an hour and a half after the sunset and later: whoever has lamps has them on, in both.
            for (clock in listOf(18.3, 19.0, 20.0, 21.0, 22.0)) assertTrue("$name at $clock: ${off(clock)}", off(clock) < .1)
        }
    }
}
