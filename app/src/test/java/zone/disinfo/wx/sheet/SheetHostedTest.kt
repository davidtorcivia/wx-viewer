package zone.disinfo.wx.sheet

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.CityNetwork
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.Fetched
import zone.disinfo.wx.city.PackServer
import zone.disinfo.wx.city.press.CityForecast
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.city.press.DayLight
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.PressWindow
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.normalizeServerUrl
import zone.disinfo.wx.print.ChipRefused
import zone.disinfo.wx.sheet.press.SheetKit
import zone.disinfo.wx.sheet.press.SheetPaper
import zone.disinfo.wx.sheet.press.SheetReader

/** Verifies Cloudflare R2 hosted regional sheets: ETag/304 catalogue merge, dynamic bounds, Range fetch & cache. */
class SheetHostedTest {
    @get:Rule val temporary = TemporaryFolder()

    private val server = PackServer()
    private val folder by lazy { File(temporary.root, "sheets") }
    private val store by lazy { SheetStore(folder, free = { 1_000_000_000L }) }
    private val scope = CoroutineScope(Job() + Dispatchers.IO)

    @After
    fun stop() {
        scope.cancel()
        server.close()
    }

    private fun settle() = runBlocking { scope.coroutineContext.job.children.toList().joinAll() }

    private val network = object : CityNetwork {
        override fun isOnline() = true
        override fun isMetered() = false
    }
    private var clock = 1_800_000_000_000L

    /** The checksums of the sheets that were opened, in turn. */
    private val opened = mutableListOf<String>()

    private fun fetcher(store: SheetStore = this.store) = SheetFetcher("https://packs.test/sheets", store, network, server.client(), { clock }, pause = {}, isOf = { bytes, entry -> SheetReader.open(bytes, entry.sha256, SheetKit.pictures).run { close(); land == entry.land } })

    private fun sheets(built: Map<String, ByteArray>, store: SheetStore = this.store) = Sheets(
        built = { name -> ByteArrayInputStream(built[name] ?: throw FileNotFoundException(name)) },
        read = { bytes, sha -> opened += sha; SheetReader.open(bytes, sha, SheetKit.pictures) },
        store = store,
        fetcher = fetcher(store),
        scope = scope,
    )

    private fun line(land: String, bytes: Int, sha: String, more: String = "") = """{"land": "$land", "bytes": $bytes, "sha256": "$sha"$more}"""
    private fun list(vararg lines: String) = """{"format": 2, "sheets": [${lines.joinToString()}]}"""
    private fun line(land: String, sheet: ByteArray) = line(land, sheet.size, CityStore.sha256(sheet))

    /** Puts these on the host and names them in its list. */
    private fun host(vararg all: Pair<String, ByteArray>) {
        for ((land, sheet) in all) server.files["/sheets/$land.${CityStore.sha256(sheet).take(12)}.sheets"] = sheet
        server.files["/sheets/catalogue.json"] = list(*all.map { (land, sheet) -> line(land, sheet) }.toTypedArray()).toByteArray()
    }

    private fun sample(land: String, edition: Int = 1) = SheetKit.sample { put("land", land); put("note", "$edition") }

    private val kansas = Place("kansas", "Kansas", 39.0, -98.0)
    private val bozeman = Place("bozeman", "Bozeman", 45.6770, -111.0429)
    private val milwaukee = Place("milwaukee", "Milwaukee", 43.04, -87.91)

    @Test
    fun hostAddressIsValidHttpsCloudflareOrigin() {
        assertEquals("https://packs.disinfo.zone/sheets", SheetHost.ADDRESS)
        assertEquals(SheetHost.ADDRESS, normalizeServerUrl(SheetHost.ADDRESS))
    }

    @Test
    fun dynamicRegionPublishedToHostMatchesByBoundsAndDownloadsOnDemand() = runBlocking {
        // A name that the app will never know by itself: SettingChoice alone says which places a land has that it does know.
        val faraway = SheetKit.sample { put("land", "faraway") }
        val sha = CityStore.sha256(faraway)
        val hostedCat = """{"format": 2, "sheets": [{"land": "faraway", "bytes": ${faraway.size}, "sha256": "$sha", "bounds": [62.0, -26.0, 68.0, -12.0]}]}"""
        server.files["/sheets/catalogue.json"] = hostedCat.toByteArray()
        server.files["/sheets/faraway.${sha.take(12)}.sheets"] = faraway

        val builtCat = """{"format": 2, "sheets": [{"land": "plains", "bytes": 100, "sha256": "${"aa".repeat(32)}"}]}"""
        val s = sheets(mapOf("catalogue.json" to builtCat.toByteArray()))
        val reykjavik = Place("reykjavik", "Reykjavik", 64.147, -21.942)

        s.look(reykjavik, listOf(reykjavik))
        settle()

        assertEquals("faraway", s.land(reykjavik.lat, reykjavik.lon))
        assertFalse(s.isPending("faraway"))
        assertEquals(1, s.arrived.value)
        assertTrue(store.of("faraway").size == 1)

        // Works completely offline once cached in SheetStore
        server.close()
        val offline = sheets(mapOf("catalogue.json" to builtCat.toByteArray()))
        assertEquals("faraway", offline.land(reykjavik.lat, reykjavik.lon))
        assertFalse(offline.isPending("faraway"))
    }

    @Test
    fun catalogueMergesNewerVersionAndDynamicBounds() {
        val sha1 = "11".repeat(32)
        val sha2 = "22".repeat(32)
        val local = checkNotNull(SheetCatalogue.read("""{"format": 2, "sheets": [{"land": "rockies", "bytes": 1000, "sha256": "$sha1"}]}"""))
        val remote = checkNotNull(
            SheetCatalogue.read(
                """{"format": 2, "sheets": [
                    {"land": "rockies", "version": 2, "bytes": 1200, "sha256": "$sha2"},
                    {"land": "faraway", "bytes": 900, "sha256": "$sha2", "bounds": [62.0, -26.0, 68.0, -12.0]}
                ]}""",
                hosted = true,
            ),
        )
        val merged = local.with(remote)
        assertEquals(2, merged["rockies"]?.version)
        assertEquals(sha2, merged["rockies"]?.sha256)
        assertEquals("rockies.2.${sha2.take(12)}.sheets", merged["rockies"]?.hosted)
        assertNotNull(merged["faraway"])
        assertEquals("faraway", merged.matching(64.1, -21.9)?.land)
        assertNull("unless somebody knows better", merged.matching(64.1, -21.9, except = setOf("faraway")))
        assertNull(merged.matching(40.7, -74.0))
    }

    /** A box round a land that the app knows would take half the towns of its neighbours with it. */
    @Test
    fun aBoxFromTheHostDoesNotTakePlacesFromTheAppsOwnTable() {
        val known = listOf("plains", "lakes", "appalachia", "northwest").map { line(it, 100, "aa".repeat(32)) }
        val s = sheets(mapOf("catalogue.json" to list(*known.toTypedArray()).toByteArray()))
        server.files["/sheets/catalogue.json"] = list(
            line("plains", 100, "aa".repeat(32), """, "bounds": [37.0, -97.3, 46.1, -80.5]"""),
            line("northwest", 100, "aa".repeat(32), """, "bounds": [64.0, -22.0, 64.2, -21.0]"""),
            line("faraway", 100, "aa".repeat(32), """, "bounds": [62.0, -26.0, 68.0, -12.0]"""),
        ).toByteArray()
        runBlocking { s.refreshCatalogue() }
        assertNotNull("the boxes have come", s.catalogue["plains"]?.bounds)
        assertEquals("lakes", s.land(milwaukee.lat, milwaukee.lon))
        assertEquals("appalachia", s.land(39.10, -84.51)) // Cincinnati
        assertEquals("plains", s.land(kansas.lat, kansas.lon))
        assertEquals("the smaller box of a known land does not hide the one that only the host knows", "faraway", s.land(64.147, -21.942))
    }

    /** What is hosted is not held to what one app may have built in: of all there are a phone fetches those of its places. */
    @Test
    fun aHostMayHaveMoreLandsThanFitIntoOneApp() = runBlocking {
        // Those the app knows and some it has never heard of, as many as are surely too much for one app, however many it knows by then. A name has letters only.
        val few = maxOf(32_000_000, SheetCatalogue.MOST_OF_ALL) / 3_500_000 + 1
        val lands = Setting.entries.map { it.land }.let { known -> known + List(maxOf(4, few - known.size)) { "new${'a' + it}" } }
        fun hosted(version: Int) = list(*lands.map { line(it, 3_500_000, "$version$version".repeat(32), """, "version": $version""") }.toTypedArray())
        assertTrue(lands.size * 3_500_000 > maxOf(32_000_000, SheetCatalogue.MOST_OF_ALL))
        server.files["/sheets/catalogue.json"] = hosted(1).toByteArray()
        val fetcher = fetcher()
        fetcher.refreshCatalogue()
        assertEquals(lands, fetcher.catalogue()?.entries?.map { it.land })
        assertEquals("and the next start has it too", lands.size, fetcher().catalogue()?.entries?.size)
        // A newer picture of an old land arrives by the same list.
        server.files["/sheets/catalogue.json"] = hosted(2).toByteArray()
        clock += SheetFetcher.CATALOGUE_AGE
        fetcher.refreshCatalogue()
        assertEquals(2, fetcher.catalogue()?.get("plains")?.version)
    }

    private val page = CityPage().apply {
        measure = object : CityPage.Measure {
            override fun window(city: CityNumbers, forecast: CityForecast): PressWindow = error("this is no city")
            override fun window(number: Double) = PressWindow(412.0, 892.0, 2.0, 172.0, 46.0, 752.0, 1.612, 78.88)
        }
    }
    private val forecast = CityForecast(Hours.of(12.0, List(48) { HourSky(Weather.Clear, 0.0) }, listOf(DayLight(6.0, 20.0)), day = 200))

    /** The checksum of the sheet that a page of [land] opens now. */
    private fun Sheets.shows(land: String): String = SheetPaper().use {
        opened.clear()
        val source = source(land, 39.0, page) { forecast }
        source.press({ it.run() }) {}.open()
        source.close()
        opened.single()
    }

    @Test
    fun theOldSheetServesUntilTheNewOneIsThereAndThenItGoes() {
        val old = sample("plains", 1)
        val new = sample("plains", 2)
        val s = sheets(mapOf("catalogue.json" to list(line("plains", old)).toByteArray()))
        host("plains" to old)
        assertTrue("nothing of it is here", s.isPending("plains"))
        s.look(kansas, emptyList())
        settle()
        assertEquals(CityStore.sha256(old), s.shows("plains"))
        // Another sheet of the same version: only the checksum tells them apart. At first the list comes and the file does not.
        host("plains" to new)
        val late = checkNotNull(server.files.remove("/sheets/plains.${CityStore.sha256(new).take(12)}.sheets"))
        clock += SheetFetcher.CATALOGUE_AGE
        s.look(kansas, emptyList())
        settle()
        assertEquals(CityStore.sha256(new), s.catalogue["plains"]?.sha256)
        assertFalse("there is something to show", s.isPending("plains"))
        assertEquals(CityStore.sha256(old), s.shows("plains"))
        server.files["/sheets/plains.${CityStore.sha256(new).take(12)}.sheets"] = late
        clock += SheetFetcher.REST + 1
        s.look(kansas, emptyList())
        settle()
        assertEquals(CityStore.sha256(new), s.shows("plains"))
        assertEquals("one file a land", listOf(CityStore.sha256(new)), store.of("plains").map { it.sha256 })
    }

    /** As the host may one day have for newer apps. */
    private fun foreign(land: String) = SheetKit.sample { put("land", land); put("need", org.json.JSONArray(listOf("wings"))) }

    @Test
    fun aSheetFromALaterTimeDoesNotCostThePhoneThePictureItHas() {
        val old = sample("plains", 1)
        val built = mapOf("catalogue.json" to list(line("plains", old)).toByteArray())
        host("plains" to old)
        sheets(built).look(kansas, emptyList())
        settle()
        host("plains" to foreign("plains"))
        repeat(3) { start ->
            clock += SheetFetcher.CATALOGUE_AGE
            val s = sheets(built)
            s.look(kansas, emptyList())
            settle()
            assertEquals("start $start", "plains", s.land(kansas.lat, kansas.lon))
            assertFalse("start $start", s.isPending("plains"))
            assertEquals("start $start", CityStore.sha256(old), s.shows("plains"))
        }
        assertEquals("and it is fetched once, not at every start", 1, server.asked.count { it.path.contains(CityStore.sha256(foreign("plains")).take(12)) })
    }

    /** As an app from before this one left it: it lies there whole, and cannot be read. */
    @Test
    fun aKeptSheetThatCannotBeReadMakesRoomForTheMendedOne() {
        val bad = foreign("plains")
        val good = sample("plains", 2)
        folder.mkdirs()
        val file = File(folder, "plains.1.${CityStore.sha256(bad)}.sheets").apply { writeBytes(bad) }
        val s = sheets(mapOf("catalogue.json" to list(line("plains", good)).toByteArray()))
        host("plains" to good)
        assertFalse(s.isPending("plains"))
        // The page opens it before the list has come.
        assertThrows(ChipRefused::class.java) { s.shows("plains") }
        assertFalse("it is gone", file.exists())
        assertEquals("the land is not taken for broken", "plains", s.land(kansas.lat, kansas.lon))
        assertTrue("but waits for the good one", s.isPending("plains"))
        s.look(kansas, emptyList())
        settle()
        assertEquals(CityStore.sha256(good), s.shows("plains"))
    }

    @Test
    fun whereNothingCanBeShownThePlaceHasThePlainPageAndNobodyWaits() {
        val bad = foreign("plains")
        val built = mapOf("catalogue.json" to list(line("plains", bad)).toByteArray())
        host("plains" to bad)
        val s = sheets(built)
        assertTrue(s.isPending("plains"))
        s.look(kansas, emptyList())
        settle()
        assertFalse(s.isPending("plains"))
        assertNull(s.land(kansas.lat, kansas.lon))
        assertEquals("the page hears of it", 1, s.arrived.value)
        assertNull("nor after the next start", sheets(built).land(kansas.lat, kansas.lon))
        // Until the host has a good one.
        val good = sample("plains", 2)
        host("plains" to good)
        clock += SheetFetcher.CATALOGUE_AGE
        val later = sheets(built)
        later.look(kansas, emptyList())
        settle()
        assertEquals(CityStore.sha256(good), later.shows("plains"))
    }

    /** What a wallpaper goes by, which stands for days: whether another sheet than its own would be opened now. */
    @Test
    fun itIsKnownWhichSheetStands() {
        val old = sample("plains", 1)
        val new = sample("plains", 2)
        val s = sheets(mapOf("catalogue.json" to list(line("plains", old)).toByteArray()))
        assertNull(s.standing("plains"))
        for (sheet in listOf(old, new)) {
            host("plains" to sheet)
            clock += SheetFetcher.CATALOGUE_AGE
            s.look(kansas, emptyList())
            settle()
            assertEquals(CityStore.sha256(sheet), s.standing("plains"))
        }
        val whole = sheets(mapOf("catalogue.json" to list(line("rockies", old)).toByteArray(), "rockies.sheets" to old))
        assertEquals("a built-in one", CityStore.sha256(old), whole.standing("rockies"))
    }

    /** An app with everything built in, and a host that has something newer. */
    @Test
    fun theBuiltInSheetServesUntilTheNewerOneHasCome() {
        val old = sample("plains", 1)
        val s = sheets(mapOf("catalogue.json" to list(line("plains", old)).toByteArray(), "plains.sheets" to old))
        host("plains" to sample("plains", 2))
        server.files.keys.removeAll { it.endsWith(".sheets") }
        s.look(kansas, emptyList())
        settle()
        assertFalse(s.isPending("plains"))
        assertEquals(CityStore.sha256(old), s.shows("plains"))
        assertEquals("the land is not taken for broken", "plains", s.land(kansas.lat, kansas.lon))
    }

    @Test
    fun tidyingGoesByTheListAndNotByTheVersionAlone() {
        val lands = listOf(sample("plains", 1), sample("plains", 2), sample("rockies", 1), sample("rockies", 2))
        folder.mkdirs()
        fun put(land: String, version: Int, sheet: ByteArray) = File(folder, "$land.$version.${CityStore.sha256(sheet)}.sheets").also { it.writeBytes(sheet); it.setLastModified(clock); clock += 60_000 }
        // As an app from before this one left them: two of one version, and an older and a newer one.
        val named = put("plains", 1, lands[0])
        put("plains", 1, lands[1])
        put("rockies", 1, lands[2])
        val newest = put("rockies", 2, lands[3])
        store.tidy(SheetCatalogue(listOf(SheetEntry("plains", lands[0].size, CityStore.sha256(lands[0])), SheetEntry("rockies", 1, "0".repeat(64), 3))))
        assertEquals("the named one; and where that is not here, the newest", setOf(named.name, newest.name), folder.list()!!.toSet())
    }

    @Test
    fun whatIsTakenFromTheShelfDoesNotPushOutWhatIsShown() = runBlocking {
        val all = arrayOf("plains" to sample("plains"), "rockies" to sample("rockies"), "lakes" to sample("lakes"))
        host(*all)
        val text = server.files.getValue("/sheets/catalogue.json")
        val small = SheetStore(folder, limit = all[0].second.size + all[2].second.size + text.size + 50L, free = { 1_000_000_000L })
        val s = sheets(mapOf("catalogue.json" to text), small)
        s.look(kansas, listOf(bozeman))
        settle()
        assertEquals(listOf(1, 1, 0), all.map { small.of(it.first).size })
        assertEquals(Fetched.Here, s.download("lakes"))
        assertEquals("the one on the screen has been here longest, and stays", listOf(1, 0, 1), all.map { small.of(it.first).size })
    }

    /** Fifteen of the heaviest and a newer one of them: nothing goes. Files without anything in them, for only their length counts. */
    @Test
    fun thePhoneHasRoomForFifteenLandsAndForAllThereAre() {
        folder.mkdirs()
        val whole = SheetStore(folder, free = { 1_000_000_000L })
        assertTrue(checkNotNull(File("src/main/assets/sheets").listFiles()).sumOf { it.length() } <= SheetStore.MAX_BYTES)
        val lands = ('a'..'o').map { "$it" }
        for (land in lands) RandomAccessFile(File(folder, "$land.1.${"0".repeat(64)}.sheets"), "rw").use { it.setLength(SheetCatalogue.MOST.toLong()) }
        assertEquals(15, lands.size)
        assertTrue(whole.makeRoom(SheetCatalogue.MOST.toLong(), "a", emptySet(), evenSaved = false))
        assertEquals(15, folder.list()!!.size)
        assertTrue("and for more the one on the screen stays", whole.makeRoom(15L * SheetCatalogue.MOST, "a", lands.toSet(), evenSaved = true))
        assertEquals(1, whole.of("a").size)
        assertFalse(whole.makeRoom(16L * SheetCatalogue.MOST, "a", lands.toSet(), evenSaved = true))
    }
}
