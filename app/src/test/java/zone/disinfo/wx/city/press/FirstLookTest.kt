package zone.disinfo.wx.city.press

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.CityPack

/** What stands there before the press has printed. */
class FirstLookTest {
    @get:Rule val folder = TemporaryFolder()

    private val list = listOf("clear" to 0.0, "clear" to 12.0, "clear" to 21.5, "rain" to 2.0, "rain" to 19.0, "snowy" to 2.0, "fog" to 8.0).map { (w, c) -> CityPack.Mood(w, c, 12, 26) }

    /** Six dots of six moments, as the kit's own reader makes them of the same noise. */
    @Test
    fun `noon in the colours of an hour is that of the kit`() {
        var z = 17L
        fun next() = (z * 16807 % 2147483647).let { z = it; (it and 255).toInt() }
        fun noise(n: Int) = IntArray(n) { (255 shl 24) or (next() shl 16) or (next() shl 8) or next() }
        val w = 30
        val h = 65
        val noon = noise(w * h)
        val blots = noise(12 * 26 * list.size)
        val want = listOf(
            Triple(Weather.Clear, 23.0, "3e2ceb 2246d3 463e6d a1564f ffc68a 5c8d1a"), Triple(Weather.Drizzle, 10.0, "452057 211b94 89417f 773f23 ff877c f14346"),
            Triple(Weather.Smoke, 3.0, "56377e 1e3e15 2a2092 c37e64 c7ff67 ffb059"), Triple(Weather.Overcast, 12.0, "0a4aeb 2f22ff 705e87 698b5c ff539a 447134"),
            Triple(Weather.Ice, 1.0, "3f596a 1225ff 93038f 825d25 fff430 593c0a"), Triple(Weather.Wind, 17.0, "1934ea 3626ff 556888 a06b49 ff7196 238234"),
        )
        for ((weather, clock, dots) in want) {
            val out = Moods.colour(noon, w, h, list, blots, weather, clock)
            assertEquals("$weather at $clock", dots, listOf(0, 29, 333, 1000, 1500, 1949).joinToString(" ") { "%06x".format(out[it] and 0xffffff) })
        }
        // Blots of another size: noon as it is.
        assertArrayEquals(noon, Moods.colour(noon, w, h, list, IntArray(5), Weather.Clear, 3.0))
    }

    @Test
    fun `the small picture lies where the press prints the same place`() {
        val g = Golden.sample
        assertEquals(listOf(0f, 0f, 412f, 892f), Moods.place(g.numbers.city, g.page(g.sizes[2]).look).toList())
        val look = g.page(g.sizes[0]).look
        assertEquals((-116.8).toFloat(), Moods.place(g.numbers.city, look)[1], .001f)
    }

    private var clock = 10_000_000L
    private val lay = PressLay(824, 1450, 0f, 10f, 2f, 1f)
    private val sha = "a1".repeat(32)
    private fun of(city: String = "door", sha256: String = sha, lay: PressLay = this.lay, weather: Weather = Weather.Rain) = LastPrint.Of(city, sha256, lay, weather)

    @Test
    fun `the last print counts for an hour in the same place under the same sky`() {
        val last = LastPrint(folder.root) { clock }
        val picture = ByteArray(5000) { (it * 7).toByte() }
        assertNull(last.take(of()))
        assertTrue(last.keep(of(), picture))
        assertArrayEquals(picture, last.take(of()))
        assertNull("another sky", last.take(of(weather = Weather.Clear)))
        assertNull("another window", last.take(of(lay = PressLay(824, 1451, 0f, 10f, 2f, 1f))))
        assertNull("another place in it", last.take(of(lay = PressLay(824, 1450, 0f, 11f, 2f, 1f))))
        assertNull("another city", last.take(of(city = "la")))
        clock += LastPrint.HOUR - 1
        assertArrayEquals("those questions did not cost the print", picture, last.take(of()))
        clock += 1
        assertNull("an hour old", last.take(of()))
        clock -= 2 * LastPrint.HOUR
        assertNull("from tomorrow", last.take(of()))
    }

    @Test
    fun `a broken print or one of another pack is thrown away`() {
        val last = LastPrint(folder.root) { clock }
        val file = File(folder.root, "door.last")
        val picture = ByteArray(300) { it.toByte() }
        last.keep(of(), picture)
        val good = file.readBytes()
        val spoils = listOf(ByteArray(0), good.copyOf(30), good.copyOf(good.size - 1), good + 1, good.copyOf().also { it[200] = 99 }, good.copyOf().also { it[70] = 1 }, ByteArray(good.size))
        for ((i, bad) in spoils.withIndex()) {
            file.writeBytes(bad)
            assertNull("$i", last.take(of()))
            assertFalse("$i", file.exists())
        }
        last.keep(of(), picture)
        assertNull(last.take(of(sha256 = "b2".repeat(32))))
        assertFalse(file.exists())
    }

    @Test
    fun `what cannot be kept is not kept`() {
        val last = LastPrint(folder.root) { clock }
        assertFalse(last.keep(of(city = "../door"), ByteArray(9)))
        assertFalse(last.keep(of(sha256 = ""), ByteArray(9)))
        assertFalse(last.keep(of(), ByteArray(0)))
        assertFalse(last.keep(of(), ByteArray(LastPrint.MAX + 1)))
        assertFalse(LastPrint(File(folder.newFile("file"), "in")) { clock }.keep(of(), ByteArray(9)))
        assertNull(last.take(of(city = "../door")))
        last.keep(of(), ByteArray(9))
        last.drop("door")
        assertNull(last.take(of()))
    }
}
