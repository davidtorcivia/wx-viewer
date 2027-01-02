package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.json.JSONObject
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
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.print.Moves
import zone.disinfo.wx.print.PackScene
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.print.SceneSource

/** Boston through the door that a page will use: from its pack to the first picture, to the print, to another weather, and gone again. The chip is of paper. */
class CitySourceTest {
    @get:Rule val temporary = TemporaryFolder()

    private val paper = PaperChip()
    private val file = File("src/main/assets/cities/door.pack").readBytes()
    private val stock = object : PressStock {
        private fun empty(w: Int, h: Int) = Grey(w, h, ByteArray(w * h))
        override fun grain() = mapOf("tS" to empty(512, 4096)) + listOf("tK", "tF", "tQ", "tB", "tG").associateWith { empty(512, 512) } + ("tD" to empty(1024, 1024))
        override fun clouds() = listOf("cu", "dk").associateWith { empty(1236, 1680) }
        override fun hairs(seed: Int) = empty(824, 1784)
    }

    /** Every finished picture is lighter than the last. No picture of the system can be made here, so what is asked for is noted. */
    private inner class Pictures : PictureCase {
        val made = ArrayList<Pixels>()
        val kept = ArrayList<Pixels>()
        val read = ArrayList<Int>()
        override fun read(file: ByteArray) = Pixels(204, 312, IntArray(204 * 312) { (looks * 6 + 40) * 0x010101 }).also { looks++ }
        private var looks = 0
        override fun bitmap(file: ByteArray): Bitmap? = null.also { read += file.size }
        override fun bitmap(picture: Pixels): Bitmap = noBitmap().also { made += picture }
        override fun file(picture: Pixels) = ByteArray(77) { 7 }.also { failing?.let { failed++; throw it }; kept += picture }
    }

    private val pictures = Pictures()
    private var failing: Throwable? = null
    @Volatile private var failed = 0
    @Volatile private var uncaught = 0
    private val page = CityPage()
    private var woken = 0
    private val open = ArrayList<SceneSource>()

    @After
    fun close() {
        open.forEach { it.close() }
        paper.close()
    }

    /** Two workers, who can be kept waiting at the [gate]. */
    private fun workers(): ExecutorService = object : ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, LinkedBlockingQueue(), { Thread(it).apply { setUncaughtExceptionHandler { _, _ -> uncaught++ } } }) {
        override fun beforeExecute(t: Thread, r: Runnable) = gate.await()
    }.also { pool = it }
    @Volatile private var gate = CountDownLatch(0)
    private lateinit var pool: ThreadPoolExecutor

    private lateinit var pack: CityPack

    private fun scene(root: File? = temporary.root, forecast: (CityNumbers) -> CityForecast = { CityForecast(it.example(), Company.Story) }): SceneSource {
        pack = CityPack.open(file, CityStore.sha256(file))
        return checkNotNull(CityEngine(page, root, stock, forecast, pictures, ::workers).scene(pack)).also { open += it }
    }

    private val proving = File("src/androidTest/assets/press/proving.pack").readBytes()

    /** The proving city, with whatever [file] is in the wardrobe, on a day that is kept. */
    private fun kept(file: ByteArray, refused: MutableList<Refusal>, read: () -> CityPack = { CityPack.open(file, CityStore.sha256(file)) }): SceneSource {
        val told = { n: CityNumbers -> CityForecast(Hours.of(18.0, List(48) { HourSky(Weather.Clear, .7, null, 60.0) }, listOf(DayLight(n.city.sunrise, n.city.sunset)), dressed = { refused.isEmpty() })) }
        val wardrobe = Wardrobe { HandedDress({ refused += it.why }, read) }
        return checkNotNull(CityEngine(page, temporary.root, stock, told, pictures, ::workers, wardrobe).scene(CityPack.open(proving, CityStore.sha256(proving)))).also { open += it }
    }

    private fun there() = page.view!!.run { CityCast(numbers).at(forecast.hours, 0.0, forecast.company).map { numbers.figures[it.figure].name } }

    @Test
    fun aDayThatIsKeptIsOnThePage() {
        page.measure = window()
        val refused = ArrayList<Refusal>()
        val press = kept(checkNotNull(javaClass.getResourceAsStream("/dress-proving.dress")).readBytes(), refused).press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        assertEquals(emptyList<Refusal>(), refused)
        assertEquals(listOf("lantern.post", "lantern.walk"), there().sorted())
        val end = System.nanoTime() + 60_000_000_000
        // Kept is only a picture with everybody in it, the day's people too.
        while (pictures.kept.isEmpty()) {
            press.work()
            press.print(0f, 0, 824, 1450)
            Thread.sleep(5)
            check(System.nanoTime() < end) { "never whole" }
        }
    }

    @Test
    fun withADressThatIsNoGoodTheCityIsThereWithout() {
        page.measure = window()
        val refused = ArrayList<Refusal>()
        val press = kept(checkNotNull(javaClass.getResourceAsStream("/dress-dc.dress")).readBytes(), refused).press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        assertEquals(listOf(Refusal.Checksum), refused)
        assertEquals(listOf("plant0"), there())
        assertNull(page.view!!.numbers.dress)
    }

    private fun spoilt(change: (JSONObject, ByteArray) -> ByteArray) = PackKit.spoilt(checkNotNull(javaClass.getResourceAsStream("/dress-proving.dress")).readBytes(), change)

    /** Nobody can tell a broken dress from a broken city but whoever reads it. If the city were blamed, its pack would be thrown away and the place would be without its page for a day. */
    @Test
    fun aDressThatIsBrokenInAnyOfItsPartsIsRefusedAndNeverTheCity() {
        page.measure = window()
        val whole = spoilt { _, b -> b }
        val parts = PackKit.sections(PackKit.table(whole))
        val evening = setOf("people.lantern.post", "people.lantern.walk")
        val broken = LinkedHashMap<String, Pair<ByteArray, Boolean>>()
        for (part in parts) {
            val id = part.getString("id")
            // What is not asked for this evening is not read, so nobody hears of it.
            val isRead = part.getString("type") == "text" || PackKit.blocks(part).any { it in evening }
            for (must in 0..1) broken["$id ends too soon, must $must"] = spoilt { p, b -> if (p["id"] == id) b.copyOf(6).also { p.put("must", must) } else b } to isRead
            for (block in PackKit.blocks(part)) broken["$block is of another width"] = spoilt { p, b ->
                b.also { p.optJSONArray("sheets")?.let { s -> List(s.length(), s::getJSONObject) }.orEmpty().filter { it.getString("n").substringBefore('/') == block }.forEach { it.put("w", it.getInt("w") + 1) } }
            } to true
        }
        assertTrue("words and blocks: ${broken.keys}", broken.size >= 6)
        for ((what, it) in broken + ("whole" to (whole to false))) {
            val (file, isHeard) = it
            val refused = java.util.concurrent.CopyOnWriteArrayList<Refusal>()
            val blamed = ArrayList<Refusal>()
            val scene = PackScene(kept(file, refused)) { e -> blamed += e.why }
            val press = scene.press({ it.run() }) { woken++ }
            press.open()
            val end = System.nanoTime() + 60_000_000_000
            var prints = 0
            while (prints < 60 || isHeard && refused.isEmpty()) {
                press.work()
                if (press.printBetween(0f, prints.toDouble(), 824, 1450)) prints++
                check(System.nanoTime() < end) { "$what: $prints prints, ${refused.size} refusals" }
            }
            assertEquals("$what: the city is blamed", emptyList<Refusal>(), blamed)
            if (isHeard) assertEquals("$what: and the page is as on any day", listOf("plant0"), there())
            else assertEquals(what, listOf("lantern.post", "lantern.walk"), there().sorted())
            if (!isHeard) assertEquals(what, emptyList<Refusal>(), refused)
            scene.close()
        }
    }

    @Test
    fun aPhoneThatIsShortOfMemoryHasFoundNothingWrongWithTheDress() {
        page.measure = window()
        val refused = ArrayList<Refusal>()
        kept(ByteArray(0), refused) { throw OutOfMemoryError("no room") }.press({ it.run() }) { woken++ }.run { open(); whole() }
        assertEquals(listOf(Refusal.Big), refused)
        assertEquals(listOf("plant0"), there())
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
        assertEquals("another number four times an hour", first, s.still(.1f))
        assertNotEquals(first, s.still(.2f))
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
        assertTrue("the last weather is still there", press.hurries)
        while (press.hurries) {
            press.work()
            assertTrue(press.printBetween(0f, 2.5, 824, 1450))
        }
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
        // Now all is unpacked, so that it could be kept: but this is an hour that somebody has turned to, and then a weather that somebody has chosen.
        repeat(5) {
            press.work()
            press.print(5f, 0, 824, 1450)
        }
        page.wish = Wish(Weather.Rain, 12.0, .7)
        val rest = System.nanoTime() + 1_300_000_000
        while (System.nanoTime() < rest) {
            press.work()
            press.print(0f, 0, 824, 1450)
        }
        assertEquals(0, pictures.kept.size)
        assertEquals("nor is it asked for", 0, paper.reads)
        page.wish = null
        // With somebody missing a picture is not kept, nor within a second of a touch.
        val touched = System.nanoTime()
        press.work()
        press.print(1f, 0, 824, 1450)
        // Hour 0 brings others, who may still be on their way.
        while (pictures.kept.isEmpty()) {
            press.work()
            press.print(0f, 0, 824, 1450)
            Thread.sleep(5)
            check(System.nanoTime() < end) { "never kept" }
        }
        assertTrue(System.nanoTime() - touched >= 1_000_000_000)
        assertEquals("whole", listOf(true), paper.readWhole)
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

    /** Two hours of answers on a page that lies open: another weather, other people, other degrees. The print goes on where it is, and no finished picture has to hide that it is laid anew. */
    @Test
    fun aNewForecastLaysNothingAnew() {
        page.measure = window()
        val s = scene(forecast = { told(it, Weather.Clear) })
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        fun at() = page.view!!.placed.run { page.lay.run { listOf<Any?>(width, height, x0, y0, dots, slide) } + listOf(numberLeft, numberRight, numberTop, numberHeight) }
        val first = at()
        val strip = page.view!!.placed.page.foot!!.toList()
        for (weather in listOf(Weather.Rain, Weather.Few, Weather.Snow, Weather.Heat, Weather.Clear)) {
            page.forecast = told(page.view!!.numbers, weather)
            // It is thought over beside the press, which prints on meanwhile, and a few times more with the new one.
            val end = System.nanoTime() + 60_000_000_000
            var more = 0
            while (more < 5) {
                press.work()
                assertTrue("$weather: the glass is empty for a moment", press.printBetween(0f, 0.0, 824, 1450))
                assertEquals("$weather", first, at())
                assertEquals("$weather", strip, page.view!!.placed.page.foot!!.toList())
                if (page.view!!.forecast.hours.weather(0.0) == weather) more++
                check(System.nanoTime() < end) { "$weather never comes" }
            }
        }
        // The city goes and comes, as it does when it dresses, with still another forecast.
        s.close()
        page.forecast = null
        val again = scene(forecast = { told(it, Weather.Snow) })
        again.still(again.still(0f))
        assertEquals(first, at())
    }

    /** An unknown chip is timed before the first picture is shown. If a forecast comes meanwhile, the bare page still gets the sharp finished picture and not the small soft one. */
    @Test
    fun aPictureThatNobodySawIsNoPrint() {
        page.measure = window()
        // Through the door that the app uses, which hands on every word.
        val press = PackScene(scene()) { throw it }.press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        assertEquals(0f, page.printed, 0f)
        press.unseen()
        assertTrue(page.printed.isNaN())
        press.whole()
        assertEquals("and the next one counts", 0f, page.printed, 0f)
    }

    private fun told(numbers: CityNumbers, weather: Weather) =
        CityForecast(Hours.of(8.0, List(48) { HourSky(weather, .7, null, 60.0) }, listOf(DayLight(numbers.city.sunrise, numbers.city.sunset))))

    /** The next start would show the present hour without them, and nobody would come to put them in. */
    @Test
    fun aPictureInWhichSomebodyIsMissingIsNotKept() {
        page.measure = window()
        val press = scene().press({ it.run() }) { woken++ }
        press.open()
        press.whole(20f)
        val end = System.nanoTime() + 60_000_000_000
        var idle = 0
        while (idle < 20) {
            press.work()
            press.print(20f, 0, 824, 1450)
            idle = if (pool.activeCount == 0 && pool.queue.isEmpty()) idle + 1 else 0
            Thread.sleep(5)
            check(System.nanoTime() < end) { "never at rest" }
        }
        // Whoever belongs into the present hour is cut by workers who do not come.
        gate = CountDownLatch(1)
        val rest = System.nanoTime() + 1_500_000_000
        while (System.nanoTime() < rest) {
            press.work()
            assertTrue("it is printed all the same", press.print(0f, 0, 824, 1450))
            Thread.sleep(5)
        }
        assertEquals(0, paper.reads)
        gate.countDown()
        while (pictures.kept.isEmpty()) {
            press.work()
            press.print(0f, 0, 824, 1450)
            Thread.sleep(5)
            check(System.nanoTime() < end) { "never kept" }
        }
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
    fun aSlowThreadBringsNothingBackAndNobodyListensTwice() {
        val s = scene()
        // The city goes while the page is measured.
        page.measure = CityPage.Measure { _, _ -> s.close(); PressWindow(412.0, 725.0, 2.0, 172.0, 46.0, 605.0, 1.612, 78.88) }
        try {
            assertNull(s.still(s.still(0f)))
        } catch (e: PackRefused) {
            assertEquals(Refusal.Closed, e.why)
        }
        assertNull("a city that has gone is on the page", page.view)
        page.measure = window()
        val next = scene()
        val press = next.press({ it.run() }) { woken++ }
        press.open()
        press.open()
        woken = 0
        page.wish = Wish(Weather.Rain, 3.0)
        assertEquals(1, woken)
    }

    @Test
    fun anOldLookIsForgottenAndTheNewestIsThere() {
        val s = scene()
        page.measure = window()
        val first = s.still(0f)
        val all = (1..40).map { s.still(it / 1f) }
        assertEquals("each its own number", 41, (all + first).toSet().size)
        assertNull(s.still(first))
        assertNotNull(s.still(all.last()))
    }

    @Test
    fun whatFailsAsideEndsNothing() {
        page.measure = window()
        failing = OutOfMemoryError("a test")
        val s = scene()
        val press = s.press({ it.run() }) { woken++ }
        press.open()
        press.whole()
        val end = System.nanoTime() + 60_000_000_000
        while (failed == 0) {
            press.work()
            press.print(0f, 0, 824, 1450)
            Thread.sleep(2)
            check(System.nanoTime() < end) { "never tried" }
        }
        Thread.sleep(50)
        press.work()
        assertTrue(press.print(0f, 0, 824, 1450))
        assertEquals("nobody saw it", 0, uncaught)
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
        /** Android's own class is hollow here, and has no door that a test may use. */
        fun noBitmap(): Bitmap = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null).let {
            it.javaClass.getMethod("allocateInstance", Class::class.java).invoke(it, Bitmap::class.java) as Bitmap
        }
    }
}
