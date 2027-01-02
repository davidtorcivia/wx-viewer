package zone.disinfo.wx.dress

import android.graphics.Bitmap
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.CityNetwork
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackServer
import zone.disinfo.wx.city.press.CityCast
import zone.disinfo.wx.city.press.CityEngine
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.Grey
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.PaperChip
import zone.disinfo.wx.city.press.PictureCase
import zone.disinfo.wx.city.press.Pixels
import zone.disinfo.wx.city.press.PressStock
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.sheet.SheetCatalogue
import zone.disinfo.wx.sheet.SheetHours
import zone.disinfo.wx.sheet.Sheets
import zone.disinfo.wx.sheet.press.Dots
import zone.disinfo.wx.sheet.press.SheetFile
import zone.disinfo.wx.sheet.press.SheetPaper
import zone.disinfo.wx.sheet.press.SheetPictures
import zone.disinfo.wx.sheet.press.SheetReader

/**
 * The whole way of a finished dress of the art library, of a city and of a land: told by the list of a host, fetched, handed to the press over the very pack of the app, worn on its day and not on the day before, and thrown away
 * after it. The chip is of paper.
 */
class RealDressTest {
    @get:Rule val temporary = TemporaryFolder()

    private val scope = CoroutineScope(Job() + Dispatchers.IO)
    private val server = PackServer()
    private val network = object : CityNetwork {
        override fun isOnline() = true
        override fun isMetered() = false
    }
    private val folder by lazy { File(temporary.root, "dresses") }
    private val zone = ZoneId.of("America/New_York")
    private var clock = 0L
    private val dresses by lazy {
        val store = CityStore(folder, Dresses.MAX_BYTES, { clock }, { 1_000_000_000L }, ending = DressEntry.ENDING)
        Dresses({ throw FileNotFoundException(it) }, store, Dresses.fetcher("https://packs.test/dresses", store, network, server.client(), { clock }, {}), scope) { clock }
    }
    private val page = CityPage().apply {
        measure = object : CityPage.Measure {
            private val window = PressWindow(412.0, 892.0, 2.0, 172.0, 46.0, 752.0, 1.612, 78.88)
            override fun window(city: CityNumbers, forecast: CityForecast) = window
            override fun window(number: Double) = window
        }
    }

    @After
    fun stop() {
        scope.cancel()
        server.close()
    }

    private fun LocalDateTime.millis() = atZone(zone).toInstant().toEpochMilli()

    /** The first one of this [kind], put on the host; and the first hour of its first day in 2027. */
    private fun hosted(kind: DressKind): Pair<DressEntry, LocalDateTime> {
        val text = File(FINISHED, DressCatalogue.FILE).readText()
        val entry = checkNotNull(DressCatalogue.read(text)).entries.first { it.over.kind == kind }
        server.files["/dresses/${DressCatalogue.FILE}"] = text.toByteArray()
        server.files["/dresses/${entry.stored.hosted}"] = File(FINISHED, entry.file).readBytes()
        val year = LocalDate.of(2027, 1, 2).atStartOfDay()
        return entry to checkNotNull(entry.days.next(year, year.plusYears(1)))
    }

    private fun look(base: DressBase, at: LocalDateTime) {
        clock = at.millis()
        dresses.look(base, emptyList())
        runBlocking { withTimeout(20_000) { while (scope.coroutineContext[Job]!!.children.any()) delay(2) } }
    }

    private fun here() = folder.list().orEmpty().filter { it.endsWith(DressEntry.ENDING) }

    /** A clear, mild week from [at] on, as a page tells it. */
    private fun forecast(dress: PageDress, at: LocalDateTime) =
        CityForecast(Hours.of(at.hour.toDouble(), List(72) { HourSky(Weather.Clear, .1, 5.0, 60.0) }, List(5) { DayLight(6.5, 18.0) }, day = at.dayOfYear).keeping(dress.kept(dress.hours)))

    @Test
    fun aCityWearsItsDressOnTheDayAndNotOnTheDayBefore() {
        val (entry, day) = hosted(DressKind.City)
        val file = File("src/main/assets/cities/${entry.over.place}.pack").readBytes()
        assertEquals("${entry.file} lies over another pack than the app has: put another finished dress in its place", CityStore.sha256(file), entry.over.sha256)
        dresses.keep(true)
        look(entry.over, day.minusDays(16))
        assertEquals("too early", emptyList<String>(), here())
        look(entry.over, day.minusDays(3))
        assertEquals(1, here().size)

        val eve = day.minusHours(10)
        val dress = PageDress(dresses, PageHours(eve.millis(), zone))
        val told = forecast(dress, eve)
        val numbers = opened(file, dress, told)
        val first = checkNotNull(numbers.dress) { "it was refused" }.first
        val cast = CityCast(numbers)
        fun guests(hour: Int) = cast.at(told.hours, hour + .5, told.company).count { it.figure >= first }
        assertEquals("nobody comes the day before", 0, (0 until 10).sumOf(::guests))
        assertTrue("and on the day somebody does", (10 until 34).filter { told.hours.isDressed(it + .5) }.sumOf(::guests) > 0)

        // Over, for the last place on earth too.
        look(entry.over, day.plusDays(4))
        assertEquals(emptyList<String>(), here())
        val after = PageDress(dresses, PageHours(day.plusDays(4).millis(), zone))
        assertNull(opened(file, after, forecast(after, day.plusDays(4))).dress)
    }

    /** Through the engine and its press, to the numbers that it prints by. */
    private fun opened(file: ByteArray, dress: PageDress, told: CityForecast): CityNumbers = PaperChip().use {
        val engine = CityEngine(page, temporary.newFolder(), Stock, { told }, Pictures, { Executors.newFixedThreadPool(2) }, dress.wardrobe)
        checkNotNull(engine.scene(CityPack.open(file, CityStore.sha256(file)))).use { scene ->
            val press = scene.press({ it.run() }) {}
            press.open()
            val end = System.nanoTime() + 60_000_000_000
            while (!press.print(0f, 0, 824, 1784)) {
                press.work()
                check(System.nanoTime() < end) { "no picture" }
            }
            checkNotNull(page.view).numbers
        }
    }

    @Test
    fun aLandWearsItsDressOnTheDayAndNotOnTheDayBefore() {
        val (entry, day) = hosted(DressKind.Land)
        val land = entry.over.place
        val assets = File("src/main/assets/sheets")
        assertEquals("${entry.file} lies over other sheets than the app has: put another finished dress in its place", checkNotNull(SheetCatalogue.read(File(assets, SheetCatalogue.FILE).readText()))[land]?.sha256, entry.over.sha256)
        dresses.keep(true)
        look(entry.over, day.minusDays(3))
        assertEquals(1, here().size)

        val eve = day.minusHours(10)
        val dress = PageDress(dresses, PageHours(eve.millis(), zone))
        val told = forecast(dress, eve)
        val worn = server.files.getValue("/dresses/${entry.stored.hosted}")
        var file: SheetFile? = null
        val sheets = Sheets({ File(assets, it).inputStream() }, { bytes, sha -> SheetReader.open(bytes, sha, Plain(bytes, worn)).also { file = it } })
        /** What the press wears at this hour. A worker reads the dress behind the first pictures, so an hour that is [kept] waits for it, and one that is not is printed forty times. */
        fun day(hour: Float, kept: Boolean) = SheetPaper().use {
            sheets.source(land, 44.0, page, dress) { told }.use { source ->
                val press = source.press({ it.run() }) {}
                press.open()
                val end = System.nanoTime() + 60_000_000_000
                var prints = 0
                while (if (kept) file?.robe == null else prints < 40) {
                    press.work()
                    if (press.printBetween(hour, prints.toDouble(), 824, 1784)) prints++
                    check(System.nanoTime() < end) { "no picture" }
                }
                file?.robe?.day.also { file = null }
            }
        }
        val days = SheetHours(told.hours, 44.0, told.hours::isDressed)
        assertEquals("nobody comes the day before", emptyList<Int>(), (0 until 10).filter { days.state(it + .5f).dress })
        assertNull(day(1f, kept = false))
        val kept = (10 until 34).filter { days.state(it + .5f).dress }
        assertTrue(kept.isNotEmpty())
        assertEquals("and on the day the dress is read and worn", entry.day, day(kept.first() + .5f, kept = true))

        look(entry.over, day.plusDays(4))
        assertEquals(emptyList<String>(), here())
        assertNull(PageDress(dresses, PageHours(day.plusDays(4).millis(), zone)).ofLand(land, entry.over.sha256))
    }

    private companion object {
        /** Finished dresses of the art library with their list, one of each kind: always the same, whatever the app itself has. */
        val FINISHED = File("src/test/resources/dresses")
    }

    private object Stock : PressStock {
        private fun empty(w: Int, h: Int) = Grey(w, h, ByteArray(w * h))
        override fun grain() = mapOf("tS" to empty(512, 4096)) + listOf("tK", "tF", "tQ", "tB", "tG").associateWith { empty(512, 512) } + ("tD" to empty(1024, 1024))
        override fun clouds() = listOf("cu", "dk").associateWith { empty(1236, 1680) }
        override fun hairs(seed: Int) = empty(824, 1784)
    }

    private object Pictures : PictureCase {
        override fun read(file: ByteArray) = Pixels(204, 312, IntArray(204 * 312))
        override fun bitmap(file: ByteArray): Bitmap? = null
        /** The system makes none here. */
        override fun bitmap(picture: Pixels): Bitmap = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null).let {
            it.javaClass.getMethod("allocateInstance", Class::class.java).invoke(it, Bitmap::class.java) as Bitmap
        }

        override fun file(picture: Pixels) = ByteArray(0)
    }

    /** Pictures of the sheets and of the dress behind them in their true size, all grey: no reader here knows their dots. */
    private class Plain(vararg files: ByteArray) : SheetPictures {
        private val parts = files.flatMap { f -> ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN).getInt(12).let { JSONObject(String(f, 16, it)) }.getJSONArray("parts").let { p -> List(p.length(), p::getJSONObject) } }

        override fun read(file: ByteArray, part: Int, shrink: Int): Dots {
            val (w, h) = listOf("w", "h").map { parts[part].getInt(it) / shrink }
            return Dots(w, h, ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder()).apply { while (hasRemaining()) putInt(-0x7f7f80); flip() })
        }
    }
}
