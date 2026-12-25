package zone.disinfo.wx.city.press

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore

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
        val numbers = File("src/debug/assets/cities/door.pack").readBytes().let { CityNumbers.of(CityPack.open(it, CityStore.sha256(it))) }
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
}
