package zone.disinfo.wx.city.press

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

class SeasonTest {
    /** The end of April, the middle of October, the middle of November. */
    private val boston = doubleArrayOf(121.0, 286.0, 319.0)

    private fun on(day: Int?, leaves: DoubleArray? = boston, hour: Double = 0.0) =
        Season.of(leaves, Hours(0.0, listOf(Spell(0.0, Weather.Clear)), listOf(DayLight(6.0, 18.0)), day = day), hour).run { listOf(turned, bare, fallen).map { Math.round(it * 100) / 100.0 } }

    @Test
    fun leavesAreGreenTurnFallAndAreGone() {
        assertEquals("in July nothing lies on the ground", listOf(0.0, 0.0, 0.0), on(190))
        assertEquals(listOf(1.0, 0.0, 1.0), on(300))
        val (_, bare, fallen) = on(20)
        assertEquals("January", listOf(1.0, 0.0), listOf(bare, fallen))
        assertTrue("some still lie when the trees are bare", on(330).let { (_, b, f) -> b == 1.0 && f > .3 })
        assertEquals(listOf(0.0, 0.0, 0.0), on(null))
        assertEquals(listOf(0.0, 0.0, 0.0), on(20, null))
    }

    @Test
    fun aForecastGoesOverTheNewYear() = assertEquals(on(2), on(365, hour = 49.0))

    @Test
    fun aYearHasItsOrder() {
        assertTrue(Season.isYear(boston))
        for (wrong in listOf(doubleArrayOf(0.0, 286.0, 319.0), doubleArrayOf(121.0, 121.0, 319.0), doubleArrayOf(121.0, 286.0, 367.0))) assertTrue(!Season.isYear(wrong))
    }

    @Test
    fun whereLeavesLieInAutumnTheGroundIsPrintedInSummer() {
        val numbers = File("src/main/assets/cities/door.pack").readBytes().let { CityNumbers.of(CityPack.open(it, CityStore.sha256(it))) }
        val page = Golden.door.page(Golden.door.sizes.first()).page
        fun inks(day: Int): (Int) -> List<Float> {
            val hours = Hours(12.0, listOf(Spell(0.0, Weather.Rain)), listOf(DayLight(6.0, 18.0)), day = day)
            val palette = CityMind(numbers, hours).frame(PressMoment(0.0), page).palette
            return { i -> List(8) { palette[(it / 4 * PressFrame.PALETTE_WIDTH + i + 1) * 4 + it % 4] } }
        }
        val leaves = numbers.inks.indices.filter { numbers.inks[it].lies != null }
        val ground = leaves.map { i -> numbers.inks.indexOfFirst { it.key == numbers.inks[i].lies && it.depth == numbers.inks[i].depth } }
        assertEquals(2, leaves.size)
        assertEquals("July", ground.map(inks(190)), leaves.map(inks(190)))
        assertTrue("October", leaves.zip(ground).all { (a, b) -> inks(295).let { it(a) != it(b) } })
    }

    /** The kit's own list, from its proof/seasons.js: the proving city with three days, and with colours on four of its inks. */
    private val seasons by lazy { JSONObject(checkNotNull(javaClass.getResourceAsStream("/proving-seasons.json")).reader().readText()) }
    private val proving = File("src/androidTest/assets/press/proving.pack").readBytes()

    private fun coloured(change: JSONObject.() -> Unit = {}): CityNumbers = CityPack.open(proving).text(CityNumbers.PART).let(::JSONObject).run {
        getJSONObject("city").put("turns", seasons.getJSONArray("turns"))
        seasons.getJSONObject("year").let { y -> for (i in y.keys()) getJSONArray("inks").getJSONObject(i.toInt() - 1).put("year", y.getJSONArray(i)) }
        change()
        CityNumbers.read(toString())
    }

    private fun palette(numbers: CityNumbers, day: Int?, weather: Weather, clock: Double) =
        CityMind(numbers, Hours(0.0, listOf(Spell(0.0, weather, .7)), listOf(DayLight(numbers.city.sunrise, numbers.city.sunset)), day = day))
            .frame(PressMoment(clock), PressPage(PressLay(824, 1450, 0f, 0f, 2f, 1f), null, null, null, null)).palette

    @Test
    fun theInksHaveTheColoursOfTheWebPressOnEveryDayOfTheYear() {
        assertEquals("seasons of another pack", CityStore.sha256(proving), seasons.getString("sha256"))
        val numbers = coloured()
        val moments = seasons.getJSONArray("moments").let { l -> List(l.length()) { l.getJSONObject(it) } }
        assertTrue(moments.mapNotNull { it.optInt("day").takeIf { d -> d > 0 } }.distinct().size >= 4)
        val seen = HashSet<List<Float>>()
        for (m in moments) {
            val day = m.optInt("day").takeIf { it > 0 }
            val weather = Weather.entries.first { it.name.lowercase() == m.getString("weather") }
            val here = palette(numbers, day, weather, m.getDouble("clock"))
            for (y in 0..1) m.getJSONArray("$y").let { told ->
                for (i in 0 until told.length()) assertEquals("day $day, $weather at ${m.get("clock")}, row $y, ink ${i / 4 + 1}, number ${i % 4}", told.getDouble(i), here[(y * PressFrame.PALETTE_WIDTH + 1) * 4 + i].toDouble(), 2e-4)
            }
            if (weather == Weather.Clear && m.getInt("clock") == 12) seen += List(3) { here[3 * 4 + it] }
        }
        assertEquals("the hill has another colour each time but in summer, when it is as it was drawn", 5, seen.size)
    }

    /** A light of the city may name an ink. In the season it was drawn in it has that colour to the last number, in another one it goes along. */
    @Test
    fun anInkThatALightNamesGoesAlongWithTheSeason() {
        val named = coloured { put("light", (optJSONObject("light") ?: JSONObject()).also { l -> seasons.getJSONObject("light").let { s -> for (n in s.keys()) l.put(n, s.getJSONObject(n)) } }) }
        val moments = seasons.getJSONArray("named").let { l -> List(l.length()) { l.getJSONObject(it) } }
        fun of(m: JSONObject, day: Int?) = palette(named, day, Weather.Clear, m.getDouble("clock"))
        for (m in moments) {
            val day = m.optInt("day").takeIf { it > 0 }
            val told = m.getJSONArray("0")
            val here = of(m, day)
            for (i in 0 until told.length()) assertEquals("day $day at ${m.get("clock")}, ink ${i / 4 + 1}, number ${i % 4}", told.getDouble(i), here[4 + i].toDouble(), 2e-4)
            // The hill has no colour for summer: it is as it was drawn.
            fun hill(p: FloatArray) = List(3) { p[3 * 4 + it] }
            if (day == 200) assertEquals(hill(of(m, null)), hill(here))
            if (day == 300 || day == 20) assertTrue("day $day at ${m.get("clock")}", hill(of(m, null)) != hill(here))
        }
        assertEquals(15, moments.size)
    }

    /** Whoever tells no day, or has no colours to tell, prints as ever. */
    @Test
    fun withoutADayOrWithoutThreeDaysNothingTurns() {
        val plain = CityNumbers.of(CityPack.open(proving))
        for (weather in listOf(Weather.Clear, Weather.Snow)) {
            val drawn = palette(plain, null, weather, 12.0)
            assertArrayEquals("no day", drawn, palette(coloured(), null, weather, 12.0), 0f)
            assertArrayEquals("a city without them", drawn, palette(plain, 300, weather, 12.0), 0f)
            assertArrayEquals("colours, and not when", drawn, palette(coloured { getJSONObject("city").remove("turns") }, 300, weather, 12.0), 0f)
        }
    }

    @Test
    fun nothingTurnsWithinAPage() {
        val numbers = coloured()
        // Day 280: the leaves are just turning. An hour of the second day has the colours of the first.
        fun hill(hour: Double) = palette(numbers, 280, Weather.Clear, hour).copyOfRange(3 * 4, 3 * 4 + 3)
        assertArrayEquals(hill(12.0), hill(36.0), 0f)
    }

    @Test
    fun threeDaysThatAreNoYearAreRefused() {
        for (wrong in listOf("[5,280,315]", "[110,160,315]", "[110,315,280]", "[110,280,360]", "[110,280]")) try {
            coloured { getJSONObject("city").put("turns", JSONArray(wrong)) }
            fail("$wrong was taken")
        } catch (e: PackRefused) {
            assertEquals(wrong, Refusal.Table, e.why)
        }
    }
}
