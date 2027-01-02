package zone.disinfo.wx.sheet

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.sheet.press.Dots
import zone.disinfo.wx.sheet.press.SheetKit
import zone.disinfo.wx.sheet.press.SheetPaper
import zone.disinfo.wx.sheet.press.SheetPictures
import zone.disinfo.wx.sheet.press.SheetReader
import zone.disinfo.wx.ui.city.landOf

/** The settings that are built into the app, and what becomes of a place whose setting is missing or broken: it has the page it always had. */
class SheetsTest {
    private val folder = File("src/main/assets/sheets")
    private fun asset(name: String): InputStream = File(folder, name).inputStream()

    @Test
    fun theListIsTrueToTheFilesAndEverySettingIsThere() {
        val list = checkNotNull(SheetCatalogue.read(asset(SheetCatalogue.FILE).readBytes().decodeToString()))
        assertEquals(checkNotNull(folder.list()).toSet(), list.entries.map { it.file }.toSet() + SheetCatalogue.FILE)
        for (e in list.entries) {
            val bytes = File(folder, e.file).readBytes()
            assertEquals(e.file, e.bytes, bytes.size)
            assertEquals(e.file, e.sha256, CityStore.sha256(bytes))
            SheetReader.open(bytes, e.sha256).use { assertEquals(e.land, it.land) }
        }
        assertTrue(list.entries.all { it.bytes <= SheetCatalogue.MOST } && list.entries.sumOf { it.bytes } <= SheetCatalogue.MOST_OF_ALL)
        // Wherever on earth one stands, there is a setting for it.
        val sheets = Sheets(::asset)
        for (lat in -90..90 step 5) for (lon in -180..180 step 5) assertNotNull("$lat, $lon", sheets.land(lat.toDouble(), lon.toDouble()))
        for (land in listOf("alaska", "appalachia", "california", "florida", "greatbasin", "hawaii", "hillcountry", "lakes", "maine", "marsh", "midwest", "northwest", "plains", "rockies", "south", "southwest")) assertNotNull(land, list[land])
    }

    @Test
    fun withoutAListOrWithAFalseOneNoPlaceHasALand() {
        assertNull(Sheets({ throw FileNotFoundException(it) }).land(39.0, -98.0))
        assertNull(Sheets({ "no list".byteInputStream() }).land(39.0, -98.0))
        assertEquals("plains", Sheets(::asset).land(39.0, -98.0))
        val good = list("plains", 100)
        assertNotNull(SheetCatalogue.read(good))
        // As many of the heaviest as there may be in one app, and one more.
        fun heavy(many: Int) = """{"format": 2, "sheets": [${('a'..'z').take(many).joinToString { entry("$it", SheetCatalogue.MOST) }}]}"""
        val most = SheetCatalogue.MOST_OF_ALL / SheetCatalogue.MOST
        assertEquals(most, SheetCatalogue.read(heavy(most))?.entries?.size)
        assertEquals("a host may have more", most + 1, SheetCatalogue.read(heavy(most + 1), hosted = true)?.entries?.size)
        for (bad in listOf(
            good.replace("\"format\": 2", "\"format\": 3"), good.replace("plains", "../plains"), good.replace("100", "0"), good.replace("100", "4000001"), good.replace("aa", "a"), good.replace("aa", "AA"), good.dropLast(1),
            """{"format": 2}""", """{"format": 2, "sheets": [${entry("plains", 1)}, ${entry("plains", 1)}]}""", heavy(most + 1),
        )) assertNull(bad, SheetCatalogue.read(bad))
    }

    private fun entry(land: String, bytes: Int, sha: String = "aa".repeat(32)) = """{"land": "$land", "bytes": $bytes, "sha256": "$sha"}"""
    private fun list(land: String, bytes: Int, sha: String = "aa".repeat(32)) = """{"format": 2, "sheets": [${entry(land, bytes, sha)}]}"""

    @Test
    fun aLandThatIsNotInTheListHasNone() {
        val sheets = Sheets({ list("maine", 100).byteInputStream() })
        assertNull(sheets.land(39.0, -98.0))
        assertEquals("maine", sheets.land(44.3, -68.2))
    }

    /** The circle of a city is its own, whether the page can print it or not. */
    @Test
    fun aPlaceHasASettingOnlyOutsideTheCirclesOfTheCities() {
        val scope = CoroutineScope(Job())
        val cities = Cities({ File("src/main/assets/cities", it).inputStream() }, CityStore(temporary.root), null, scope)
        val sheets = Sheets(::asset)
        fun land(name: String, lat: Double, lon: Double) = landOf(Place(name, name, lat, lon), cities, sheets)
        for ((name, at) in mapOf("Boston" to (42.3601 to -71.0589), "New York" to (40.7128 to -74.006), "Los Angeles" to (34.0522 to -118.2437), "Atlanta" to (33.749 to -84.388), "Augusta" to (33.474 to -81.975))) {
            assertNull(name, land(name, at.first, at.second))
        }
        assertEquals("rockies", land("Bozeman", 45.6770, -111.0429))
        assertEquals("southwest", land("Marfa", 30.309, -104.021))
        assertNotNull(land("Worcester", 42.263, -71.802))
        scope.cancel()
    }

    @get:Rule val temporary = TemporaryFolder()

    private val page = CityPage().apply {
        measure = object : CityPage.Measure {
            override fun window(city: CityNumbers, forecast: CityForecast): PressWindow = error("this is no city")
            override fun window(number: Double) = PressWindow(412.0, 892.0, 2.0, 172.0, 46.0, 752.0, 1.612, 78.88)
        }
    }
    private val forecast = CityForecast(Hours.of(12.0, List(48) { HourSky(Weather.Clear, 0.0) }, listOf(DayLight(6.0, 20.0)), day = 200))

    /** Whatever is wrong with a pack: the page hears that the press cannot be had, and the place has no land any more. */
    @Test
    fun aBrokenPackIsOfferedOnce() {
        val file = SheetKit.sample { put("land", "plains") }
        val other = file.copyOf().also { it[it.size - 1]++ }
        val foreign = SheetKit.sample()
        for ((what, bytes, told) in listOf(
            Triple("missing", null, file), Triple("another", other, file), Triple("shorter", file.copyOf(file.size - 1), file), Triple("longer", file + 0, file), Triple("of another land", foreign, foreign),
            Triple("no pack at all", ByteArray(200), ByteArray(200)),
        )) {
            val sheets = Sheets({ name -> if (name == SheetCatalogue.FILE) list("plains", told.size, CityStore.sha256(told)).byteInputStream() else (bytes ?: throw FileNotFoundException(name)).inputStream() }, SheetReader::open)
            assertEquals("plains", sheets.land(39.0, -98.0))
            val source = sheets.source("plains", 39.0, page) { forecast }
            try {
                source.still(source.still(0f))
                throw AssertionError("$what was shown")
            } catch (e: IOException) {
                // That is what the page knows how to deal with; and the loop of the press knows this:
                assertThrows(what, ChipRefused::class.java) { source.press({ it.run() }) {} }
            }
            source.close()
            assertNull(what, sheets.land(39.0, -98.0))
            assertNull(what, page.sheet)
            assertEquals("whoever shows it hears of it", 1, sheets.arrived.value)
        }
    }

    /** One picture for which there was no room takes nothing away: a moment later it is there. */
    @Test
    fun aMomentWithoutMemoryBreaksNothing() {
        val file = SheetKit.sample { put("land", "plains") }
        var isShort = true
        val sheets = Sheets({ name -> if (name == SheetCatalogue.FILE) list("plains", file.size, CityStore.sha256(file)).byteInputStream() else file.inputStream() }, { bytes, sha ->
            SheetReader.open(bytes, sha, object : SheetPictures {
                override fun read(file: ByteArray, part: Int, shrink: Int): Dots? = if (isShort && shrink == 1) throw OutOfMemoryError() else SheetKit.pictures.read(file, part, shrink)
            })
        })
        val short = CityPage().apply { measure = page.measure }
        val source = sheets.source("plains", 39.0, short) { forecast }
        assertEquals(Refusal.Big, assertThrows(PackRefused::class.java) { source.still(source.still(0f)) }.why)
        assertEquals("plains", sheets.land(39.0, -98.0))
        assertEquals(0, sheets.arrived.value)
        isShort = false
        assertNotNull(checkNotNull(short.sheet).inks(0f, null))
        source.close()
    }

    @Test
    fun aSoundPackIsShownAndOneThatWasLetGoIsNotBroken() = SheetPaper().use {
        val file = SheetKit.sample { put("land", "plains") }
        val sheets = Sheets({ name -> if (name == SheetCatalogue.FILE) list("plains", file.size, CityStore.sha256(file)).byteInputStream() else file.inputStream() }, { bytes, sha -> SheetReader.open(bytes, sha, SheetKit.pictures) })
        val source = sheets.source("plains", 39.0, page) { forecast }
        source.press({ it.run() }) {}.open()
        source.close()
        try {
            source.press({ it.run() }) {}
        } catch (e: ChipRefused) {
            // It is gone.
        }
        assertEquals("plains", sheets.land(39.0, -98.0))
        assertEquals(0, sheets.arrived.value)
    }
}
