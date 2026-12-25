package zone.disinfo.wx.city.press

import java.nio.ByteBuffer
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import java.io.File

class CityDaysTest {
    private val numbers by lazy { File("src/debug/assets/cities/door.pack").readBytes().let { CityNumbers.of(CityPack.open(it, CityStore.sha256(it))) } }

    /** From 2 PM on, ten days. */
    private fun hours(weather: (Int) -> Weather) = Hours.of(14.0, List(10 * 24) { HourSky(weather(it), .6, 6.0) }, List(11) { DayLight(6.8, 18.1) }, emptyList(), 0.0, 290)
    private val noons = List(9) { 22 + 24 * it }

    @Test
    fun aDayIsPrintedInItsWeatherAndInTheSun() {
        val hours = hours { Weather.Clear }
        val at = CityDays.hours(numbers, hours, Company.Weather, noons)
        assertEquals(noons.size, at.size)
        assertTrue("$at", at[0] in noons[0] - 2..noons[0] + 2)
        for ((noon, h) in noons.zip(at)) assertTrue("$at", h in noon - 5..noon + 5 && hours.clock(h.toDouble()) in 7.3..17.8)
        // Rain only from eleven to one: no other hour shows it.
        val rain = CityDays.hours(numbers, hours { if (it % 24 in 21..23) Weather.Rain else Weather.Clear }, Company.Weather, noons)
        for ((noon, h) in noons.zip(rain)) assertTrue("$rain", h in noon - 1..noon + 1)
    }

    /** Fair for nine days: morning, noon, afternoon and the low sun take turns. */
    @Test
    fun daysOfTheSameWeatherAreOfDifferentHours() {
        val clocks = CityDays.hours(numbers, hours { Weather.Clear }, Company.Weather, noons).zip(noons).map { (h, noon) -> 12 + h - noon }
        assertTrue("$clocks", clocks.zipWithNext().all { (a, b) -> abs(a - b) >= 2 })
        assertTrue("$clocks", clocks.any { it <= 8 } && clocks.any { it >= 16 } && clocks.distinct().size >= 4)
    }

    /** At eleven in the night today has no noon any more: it is printed as it is now. */
    @Test
    fun aDayWithoutSunIsPrintedAsItIs() {
        val hours = Hours.of(23.0, List(48) { HourSky(Weather.Clear, .6, 6.0) }, List(3) { DayLight(6.8, 18.1) }, emptyList(), 0.0, 290)
        assertEquals(listOf(0), CityDays.hours(numbers, hours, Company.Weather, listOf(0)))
    }

    @Test
    fun neighboursAreNotTheSamePicture() {
        val hours = hours { Weather.Clear }
        val cast = CityCast(numbers)
        val folk = CityDays.hours(numbers, hours, Company.Weather, noons).map { h ->
            cast.at(hours, h.toDouble(), Company.Weather).filter { !it.plant && !it.soft }.map { it.figure }.toSet()
        }
        assertTrue("$folk", folk.distinct().size > 1)
        assertTrue("$folk", folk.zipWithNext().count { (a, b) -> a == b } <= 2)
    }

    @Test
    fun aPictureFromTheChipIsTurnedUprightCutAndMadeSmaller() {
        // Four rows of four, the lowest first: 10, 20, 30, 40.
        val bytes = ByteBuffer.wrap(ByteArray(4 * 4 * 4) { i -> if (i % 4 == 3) -1 else (10 + 10 * (i / 16)).toByte() })
        val whole = CityDays.smaller(bytes, 4, 4, 1f, 99)
        assertEquals(listOf(4, 4), listOf(whole.width, whole.height))
        assertArrayEquals(intArrayOf(40, 30, 20, 10), IntArray(4) { whole.dots[it * 4] and 255 })
        val half = CityDays.smaller(bytes, 4, 4, .5f, 2)
        assertEquals(listOf(2, 1), listOf(half.width, half.height))
        assertArrayEquals(intArrayOf(35, 35), IntArray(2) { half.dots[it] shr 8 and 255 })
        assertEquals(-1, half.dots[0] shr 24)
    }

    @Test
    fun aLowFrameShowsSomebodyOrTheSkyline() {
        // A small phone and a tablet, with somebody who kneels in front.
        val pages = listOf(floatArrayOf(360f, 520f, 385f, 104f, 430f, 235f, 510f), floatArrayOf(820f, 1046f, 745f, 260f, 790f, 520f, 1010f))
        for ((wide, high, horizon, x0, y0, x1, y1) in pages) for (aspect in listOf(1.9f, 2.2f, 2.5f)) for (i in 0 until 10) {
            val c = DayCut.of(i, aspect, wide, high, horizon, listOf(floatArrayOf(x0, y0, x1, y1)))
            val isSomebody = x0 >= c.left && x1 <= c.left + c.width && y0 >= c.top && y1 <= c.top + c.height
            assertTrue("$i, $aspect: ${c.left} ${c.top} ${c.width} ${c.height}", isSomebody || horizon > c.top + c.height * .12f && horizon < c.top + c.height * .8f)
        }
    }

    @Test
    fun someOfTenPrintsGoCloseToSomebody() {
        val her = floatArrayOf(60f, 520f, 170f, 690f)
        val cuts = List(10) { i -> DayCut.of(i, 1.1f, 412f, 772f, 430f, listOf(her)) }
        val close = cuts.filter { (her[3] - her[1]) / it.height > .6f }
        assertTrue("${close.size}", close.size in 2..3)
        for (c in close) assertTrue(her[0] >= c.left && her[2] <= c.left + c.width && her[1] >= c.top && her[3] <= c.top + c.height)
    }

    @Test
    fun aCutLiesOnThePageAndLeavesPeopleWhole() {
        val people = listOf(floatArrayOf(40f, 520f, 110f, 700f), floatArrayOf(300f, 500f, 352f, 690f))
        val cuts = List(10) { i -> DayCut.of(i, if (i % 3 == 0) 1.4f else .95f, 412f, 772f, 430f, people) }
        for ((i, c) in cuts.withIndex()) {
            assertTrue(c.left >= -.01f && c.top >= -.01f && c.left + c.width <= 412.01f && c.top + c.height <= 772.01f)
            assertTrue("the skyline is in it, but for a close one", i % 4 == 2 || 430f > c.top && 430f < c.top + c.height)
            for (p in people) {
                val inside = p[0] < c.left + c.width && p[2] > c.left && p[1] < c.top + c.height && p[3] > c.top
                val whole = p[0] >= c.left && p[2] <= c.left + c.width && p[1] >= c.top && p[3] <= c.top + c.height
                assertTrue("${c.left} ${c.top} ${c.width} ${c.height} cuts somebody", !inside || whole)
            }
        }
        assertTrue("not ten times the same", cuts.zipWithNext().all { (a, b) -> a.left != b.left || a.top != b.top || a.width != b.width })
        // A low and broad window takes all the width there is.
        assertEquals(100f, DayCut.of(0, 4f, 800f, 100f, 50f, emptyList()).height, .01f)
    }
}

private operator fun FloatArray.component6() = this[5]
private operator fun FloatArray.component7() = this[6]
