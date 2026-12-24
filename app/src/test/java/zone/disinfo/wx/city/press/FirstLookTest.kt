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

    private val door = Golden.door
    private val lights = CityLight(door.numbers)
    private fun light(weather: Weather, clock: Double, amount: Double = .7) = lights.at(door.hours, 0.0, Wish(weather, clock, amount))
    private fun plain(grey: Int) = Pixels(2, 3, IntArray(6) { 255 shl 24 or grey * 0x010101 })

    private val some = listOf(Weather.Clear to 0.0, Weather.Clear to 12.0, Weather.Clear to 18.0, Weather.Rain to 12.0, Weather.Fog to 12.0, Weather.Snow to 0.0)
    private val looks = FinishedLooks(some.indices.map { plain(it * 30) }, some.map { (w, c) -> light(w, c) })

    @Test
    fun `a light that has a finished picture gets that one and no other`() {
        for ((i, it) in some.withIndex()) assertEquals("$it", i * 30, looks.at(light(it.first, it.second)).dots[0] and 255)
    }

    @Test
    fun `between two pictures the nearest two are mixed and nothing jumps`() {
        val dusk = looks.at(light(Weather.Clear, 18.6)).dots[0] and 255
        assertTrue("$dusk", dusk in 1..59)
        val grey = (1800..1930).map { looks.at(light(Weather.Clear, it / 100.0)).dots[0] and 255 }
        assertTrue("$grey", grey.zipWithNext().all { (a, b) -> kotlin.math.abs(a - b) <= 4 })
        assertEquals("less rain is still rain", 3, looks.nearest(light(Weather.Rain, 12.5, .5)).let { (i, j, t) -> if (t < .5) i else j })
    }

    @Test
    fun `the pack brings a picture for whatever weather and hour comes`() {
        val pack = CityPack.open(File("src/debug/assets/cities/door.pack").readBytes())
        val names = ArrayList<String>()
        pack.use { p -> p.pictures("looks") { about, _ -> names += about.name } }
        assertEquals(35, names.size)
        // By their light alone, for nothing here can unpack them. 25 is a tenth of all from black to white, over the sky.
        val all = names.map { n -> light(Weather.entries.first { it.name.lowercase() == n.substringBefore('@') }, n.substringAfter('@').toDouble()) }
        val looks = FinishedLooks(all.map { plain(9) }, all)
        var worst = 0.0 to ""
        for (w in Weather.entries) for (c in 0..47) {
            val want = light(w, c / 2.0)
            val (i, j, t) = looks.nearest(want)
            var far = 0.0
            for (row in 0 until Tone.ROWS) far = maxOf(far, kotlin.math.abs(all[i].tone.sky(row)[0] * (1 - t) + all[j].tone.sky(row)[0] * t - want.tone.sky(row)[0]))
            if (far > worst.first) worst = far to "$w at ${c / 2.0}: ${names[i]} and ${names[j]}, $t"
        }
        println("a finished picture's sky is at most ${worst.first} off in lightness, ${worst.second}")
        assertTrue("$worst", worst.first < .10)
    }

    @Test
    fun `the small picture lies where the press prints the same place`() {
        val g = Golden.sample
        val master = g.numbers.city.master.map { it.toFloat() }
        assertEquals(master, FinishedLooks.place(g.numbers.city, g.page(g.sizes[2]).look).toList())
        val look = g.page(g.sizes[0]).look
        assertEquals(((master[1] - look.y0) * look.scale).toFloat(), FinishedLooks.place(g.numbers.city, look)[1], .001f)
        // It is of the whole sheet, so it goes as far as the press goes, on any window.
        for (g in Golden.both) for (z in g.sizes) g.page(z).let { p ->
            val at = FinishedLooks.place(g.numbers.city, p.look)
            val lay = p.page.lay
            val dp = lay.dots / p.look.scale
            assertTrue("${at.toList()}", at[0] <= .5 && at[1] <= 30 && at[2] >= lay.width / dp - .5 && at[3] >= lay.height / dp - 60)
        }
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
