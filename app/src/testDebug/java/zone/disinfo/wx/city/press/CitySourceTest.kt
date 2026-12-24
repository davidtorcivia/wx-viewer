package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import java.io.File
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.print.SceneSource

/** Boston through the door that a page will use: from its pack to the first picture, to the print, to another weather, and gone again. The chip is of paper. */
class CitySourceTest {
    @get:Rule val temporary = TemporaryFolder()

    private val paper = PaperChip()
    private val file = File("src/debug/assets/cities/door.pack").readBytes()
    private val stock = object : PressStock {
        private fun empty(w: Int, h: Int) = Grey(w, h, ByteArray(w * h))
        override fun grain() = mapOf("tS" to empty(512, 4096)) + listOf("tK", "tF", "tQ", "tB", "tG").associateWith { empty(512, 512) } + ("tD" to empty(1024, 1024))
        override fun clouds() = listOf("cu", "dk").associateWith { empty(1236, 1680) }
        override fun hairs(seed: Int) = empty(824, 1784)
    }

    /** The first picture is grey, the blots of every moment lighter than the last. No picture of the system can be made here, so what is asked for is noted. */
    private inner class Pictures : PictureCase {
        val made = ArrayList<Pixels>()
        val kept = ArrayList<Pixels>()
        val read = ArrayList<Int>()
        override fun read(file: ByteArray) = if (read.isEmpty()) Pixels(206, 446, IntArray(206 * 446) { 0x808080 }).also { read += 0 } else Pixels(12 * MOODS, 26, IntArray(12 * MOODS * 26) { (it % (12 * MOODS) / 12 * 8 + 40) * 0x010101 })
        override fun bitmap(file: ByteArray): Bitmap? = null.also { read += file.size }
        override fun bitmap(picture: Pixels): Bitmap = noBitmap().also { made += picture }
        override fun file(picture: Pixels) = ByteArray(77) { 7 }.also { kept += picture }
    }

    private val pictures = Pictures()
    private val page = CityPage()
    private var woken = 0
    private val open = ArrayList<SceneSource>()

    @After
    fun close() {
        open.forEach { it.close() }
        paper.close()
    }

    private lateinit var pack: CityPack

    private fun scene(root: File? = temporary.root, forecast: (CityNumbers) -> CityForecast = { CityForecast(it.example(), Company.Story) }): SceneSource {
        pack = CityPack.open(file, CityStore.sha256(file))
        return checkNotNull(CityEngine(page, root, stock, forecast, pictures, { Executors.newFixedThreadPool(2) }).scene(pack)).also { open += it }
    }

    private fun window(width: Double = 412.0, height: Double = 725.0, foot: Double = height - 120) = CityPage.Measure { _, _ -> PressWindow(width, height, 2.0, 172.0, 46.0, foot, 1.612, 78.88) }

    private fun ScenePress.whole(hour: Float = 0f, step: Double = 0.0, width: Int = 824, height: Int = 1450) {
        val end = System.nanoTime() + 60_000_000_000
        do {
            work()
            check(System.nanoTime() < end) { "no picture" }
        } while (!printBetween(hour, step, width, height))
    }

    @Test
    fun beforeThePageHasASizeThereIsNoPictureAndNoFault() {
        val s = scene()
        assertTrue(s.fills)
        assertNull(s.still(s.still(0f)))
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        repeat(3) { press.work() }
        assertFalse(press.print(0f, 0, 824, 1450))
        assertNull(page.view)
        woken = 0
        page.measure = window()
        assertTrue("whoever sleeps is woken", woken > 0)
        assertTrue(press.work())
        press.whole()
        assertNotNull(page.view)
        assertEquals(1, paper.pictures)
    }

    @Test
    fun theFirstPictureFillsTheWindowInTheColoursOfTheHourAndTheWeather() {
        val s = scene()
        page.measure = window()
        val first = s.still(0f)
        s.still(first)
        assertEquals("the shape of the window", 412.0 / 725, pictures.made.single().let { it.width.toDouble() / it.height }, .01)
        assertEquals("another number only at the half hour", first, s.still(.4f))
        assertNotEquals(first, s.still(.6f))
        val night = s.still(9f)
        s.still(night)
        fun Pixels.middle() = dots[height / 2 * width + width / 2] and 255
        assertNotEquals(pictures.made[0].middle(), pictures.made[1].middle())
        page.wish = Wish(Weather.Snow, 12.0, .7)
        val snow = s.still(9f)
        assertNotEquals(night, snow)
        assertEquals("under a chosen weather its own clock counts", snow, s.still(10f))
        page.wish = null
        assertEquals(night, s.still(9f))
        page.measure = window(360.0, 640.0)
        assertNotEquals(night, s.still(9f))
    }

    @Test
    fun strokesFallWhereRainFalls() {
        val s = scene()
        assertNull("nobody knows where yet", s.strokes(7f))
        page.measure = window()
        s.still(s.still(0f))
        assertNull(s.strokes(0f))
        val rain = checkNotNull(s.strokes(7f))
        assertEquals(-130.0, rain.air[0], 0.0)
        assertEquals(page.view!!.placed.look.scale, rain.scale, 0.0)
        page.wish = Wish(Weather.Rain, 12.0, .7)
        assertNotEquals("by day they are darker", rain.colour, s.strokes(0f)!!.colour)
        page.wish = Wish(Weather.Clear, 12.0, .7)
        assertNull(s.strokes(7f))
    }

    @Test
    fun aChosenWeatherAndACoarserGlassArePrintedByTheSamePress() {
        val s = scene()
        page.measure = window()
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        assertEquals("water and a flag", Moves.Steps, press.moves)
        val laid = paper.made
        woken = 0
        page.wish = Wish(Weather.Snow, 12.0, .7)
        assertTrue(woken > 0)
        assertTrue("there is something new to print", press.work())
        assertTrue("at once: the place stays laid", press.printBetween(0f, 2.5, 824, 1450))
        assertEquals(Moves.Falls, press.moves)
        // Another glass: laid anew, and not a dot more of the old one stays.
        assertFalse(press.printBetween(0f, 2.5, 412, 725))
        press.whole(width = 412, height = 725)
        assertTrue(paper.made > laid)
        // The words lie elsewhere: the same.
        page.measure = window(foot = 560.0)
        press.work()
        press.whole(width = 412, height = 725)
    }

    @Test
    fun whenAllIsUnpackedThePictureOfThePresentHourIsKeptForTheNextTime() {
        page.measure = window()
        val s = scene()
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        press.whole(5f)
        val end = System.nanoTime() + 60_000_000_000
        while (!File(temporary.root, "planes").walk().any { it.name.contains("smoke", true) || it.isFile } || !press.work()) {
            Thread.sleep(5)
            check(System.nanoTime() < end) { "never unpacked" }
        }
        press.print(5f, 0, 824, 1450)
        assertEquals("not an hour that somebody has turned to", 0, pictures.kept.size)
        // Hour 0 brings others, who may still be on their way.
        while (pictures.kept.isEmpty()) {
            press.work()
            press.print(0f, 0, 824, 1450)
            Thread.sleep(5)
            check(System.nanoTime() < end) { "never kept" }
        }
        repeat(3) { press.print(0f, it, 824, 1450) }
        s.close()
        assertEquals(1, pictures.kept.size)
        assertEquals(824 to 1450, pictures.kept[0].let { it.width to it.height })

        val again = scene()
        again.still(again.still(0f))
        assertTrue("the same view is read again: ${pictures.read}", 77 in pictures.read)
        pictures.read.clear()
        again.still(again.still(1f))
        assertFalse(77 in pictures.read)
    }

    @Test
    fun aClosedCityHoldsNothingAndItsPressRefuses() {
        page.measure = window()
        val s = scene()
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        s.close()
        s.close()
        assertNull(page.view)
        assertEquals(Refusal.Closed, assertThrows(PackRefused::class.java) { pack.text(CityNumbers.PART) }.why)
        woken = 0
        page.wish = Wish(Weather.Rain, 3.0)
        assertEquals("it no longer listens", 0, woken)
        assertThrows(ChipRefused::class.java) { s.press({ it.run() }) {}.open() }
        assertFalse(page.view != null)
    }

    @Test
    fun theNextSceneOfTheSamePageIsNotTakenAwayByTheOldOne() {
        page.measure = window()
        val old = scene().also { it.still(it.still(0f)) }
        val new = scene().also { it.still(it.still(0f)) }
        val view = page.view
        old.close()
        assertEquals(view, page.view)
        new.close()
        assertNull(page.view)
    }

    private companion object {
        const val MOODS = 25

        /** Android's own class is hollow here, and has no door that a test may use. */
        fun noBitmap(): Bitmap = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null).let {
            it.javaClass.getMethod("allocateInstance", Class::class.java).invoke(it, Bitmap::class.java) as Bitmap
        }
    }
}
