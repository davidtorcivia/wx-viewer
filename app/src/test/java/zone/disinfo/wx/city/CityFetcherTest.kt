package zone.disinfo.wx.city

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** How a pack comes from a host: a server on this machine, the app's own HTTP code, and everything that can go wrong. */
class CityFetcherTest {
    @get:Rule val temporary = TemporaryFolder()

    private val server = PackServer()
    private val folder by lazy { File(temporary.root, "cities") }
    private var clock = 1_800_000_000_000L
    private var free = 1_000_000_000L
    private var online = true
    private var metered = false
    private var disk: (File, Boolean) -> OutputStream = ::FileOutputStream
    private val network = object : CityNetwork {
        override fun isOnline() = online
        override fun isMetered() = metered
    }
    private val pauses = mutableListOf<Long>()

    private fun store(limit: Long = CityStore.MAX_BYTES) = CityStore(folder, limit, { clock }, { free }, { f, more -> disk(f, more) })
    private val store by lazy { store() }
    private val fetcher by lazy { fetcher(store) }
    private fun fetcher(store: CityStore) = CityFetcher("https://packs.test/v", store, network, server.client(), { clock }, { pauses += it })

    @After
    fun stop() = server.close()

    /** Not packed as a pack: to the fetcher they are bytes with a checksum. */
    private fun bytes(size: Int, seed: Int = 1) = ByteArray(size).also { java.util.Random(seed.toLong()).nextBytes(it) }

    private fun entry(b: ByteArray, city: String = "la", version: Int = 1) =
        CityEntry(city, city, version, 1, 1, b.size, PackKit.sha(b), CityEntry.Circle(34.0, -118.0, 50.0))

    private fun host(b: ByteArray, city: String = "la", version: Int = 1): CityEntry = entry(b, city, version).also { server.files["/v/${it.hosted}"] = b }

    private fun fetch(e: CityEntry, shown: Boolean = true, by: CityFetcher = fetcher) = runBlocking { by.fetch(e, CityUse(e.city.takeIf { shown }, setOf(e.city)), shown) }

    private fun names() = folder.list().orEmpty().toSet()

    @Test
    fun aPackComesWholeAndLiesUnderItsChecksum() {
        val b = bytes(200_000)
        val e = host(b)
        assertEquals(Fetched.Here, fetch(e))
        assertEquals(setOf("la.1.${e.sha256}.pack"), names())
        assertArrayEquals(b, store.read(store.of("la").single()))
        // Its address says nothing but which pack it is, and neither does the request.
        val asked = server.asked.single()
        assertEquals("/v/la.1.${e.sha256.take(12)}.pack", asked.path)
        assertEquals(emptySet<String>(), asked.headers.keys - setOf("accept", "accept-encoding", "user-agent", "host", "connection", "cache-control", "pragma"))
        assertEquals("identity", asked.headers["accept-encoding"])
        assertEquals("it is here already", Fetched.Here, fetch(e))
        assertEquals(1, server.asked.size)
    }

    @Test
    fun anInterruptedPackGoesOnWhereItBrokeOff() {
        val b = bytes(300_000)
        val e = host(b)
        server.cuts += 100_000
        assertEquals(Fetched.Here, fetch(e))
        assertArrayEquals(b, store.read(store.of("la").single()))
        assertEquals(2, server.asked.size)
        val from = server.asked[1].headers.getValue("range").removePrefix("bytes=").removeSuffix("-").toInt()
        assertTrue("$from", from in 1..100_000)
        assertEquals(listOf(1000L), pauses)
    }

    @Test
    fun whatCameIsKeptForTheNextStartOfTheApp() {
        val b = bytes(300_000)
        val e = host(b)
        server.cuts.addAll(listOf(100_000, 50_000, 50_000))
        assertEquals("three times and no more", Fetched.Interrupted, fetch(e))
        assertEquals(3, server.asked.size)
        assertEquals(setOf("la.1.${e.sha256}.part"), names())
        assertEquals("not again at once", Fetched.Resting, fetch(e))
        assertEquals(3, server.asked.size)
        // Another start: another store, another fetcher, the same folder.
        val later = store()
        assertTrue("${later.begun(e)}", later.begun(e) in 1..200_000)
        assertEquals(Fetched.Here, fetch(e, by = fetcher(later)))
        assertTrue(server.asked.last().headers.containsKey("range"))
        assertArrayEquals(b, later.read(later.of("la").single()))
    }

    @Test
    fun aHostThatKnowsNoRangesSendsItAnew() {
        val b = bytes(120_000)
        val e = host(b)
        server.ranges = false
        server.cuts += 60_000
        assertEquals(Fetched.Here, fetch(e))
        assertArrayEquals(b, store.read(store.of("la").single()))
    }

    @Test
    fun aSpoiltBeginningIsThrownAwayAndFetchedOnceMore() {
        val b = bytes(120_000)
        val e = host(b)
        folder.mkdirs()
        File(folder, "la.1.${e.sha256}.part").writeBytes(bytes(50_000, seed = 9))
        assertEquals(Fetched.Here, fetch(e))
        assertEquals(listOf(true, false), server.asked.map { "range" in it.headers })
        assertArrayEquals(b, store.read(store.of("la").single()))
    }

    @Test
    fun aBeginningThatIsAllThereNeedsNoNetwork() {
        val b = bytes(20_000)
        val e = host(b)
        folder.mkdirs()
        File(folder, "la.1.${e.sha256}.part").writeBytes(b)
        online = false
        assertEquals(Fetched.Here, fetch(e))
        assertTrue(server.asked.isEmpty())
    }

    @Test
    fun aPackThatIsNotWhatWasPromisedIsNeverKept() {
        val e = host(bytes(80_000))
        server.files["/v/${e.hosted}"] = bytes(80_000, seed = 2)
        assertEquals(Fetched.Damaged, fetch(e))
        assertEquals(1, server.asked.size)
        assertTrue(store.of("la").isEmpty())
        // Neither again today, nor after a new start.
        assertEquals(Fetched.Damaged, fetch(e, by = fetcher(store())))
        assertEquals(1, server.asked.size)
        clock += CityStore.CONDEMNED
        assertEquals(Fetched.Damaged, fetch(e, by = fetcher(store())))
        assertEquals(2, server.asked.size)
    }

    @Test
    fun anotherSizeThanPromisedIsNotEvenRead() {
        val e = host(bytes(80_000))
        for (size in listOf(79_999, 80_001, 9_000_000)) {
            server.files["/v/${e.hosted}"] = bytes(size)
            clock += CityFetcher.REST + 1
            assertEquals("$size", Fetched.Refused, fetch(e))
            assertEquals(emptySet<String>(), names())
        }
    }

    @Test
    fun aHostThatNeverStopsIsCutOffAtThePromisedSize() {
        val e = host(bytes(80_000))
        server.tellLength = false
        server.files["/v/${e.hosted}"] = bytes(5_000_000)
        assertEquals(Fetched.Refused, fetch(e))
        assertEquals(emptySet<String>(), names())
    }

    @Test
    fun otherAnswersLeaveEverythingAsItWas() {
        val e = host(bytes(1000))
        for (code in listOf(301, 403, 404, 416, 429, 500)) {
            server.code = code
            clock += CityFetcher.REST + 1
            assertEquals("$code", Fetched.Refused, fetch(e))
            assertTrue(names().isEmpty())
        }
    }

    @Test
    fun withoutANetworkNothingIsAskedAndNothingRests() {
        val e = host(bytes(1000))
        online = false
        assertEquals(Fetched.Offline, fetch(e))
        assertTrue(server.asked.isEmpty())
        online = true
        assertEquals(Fetched.Here, fetch(e))
    }

    @Test
    fun aNetworkThatCostsMoneyGetsASmallAllowance() {
        metered = true
        val packs = (1..6).map { host(bytes(1_000_000, it), "c$it") }
        assertEquals(List(5) { Fetched.Here } + Fetched.Metered, packs.map { fetch(it) })
        assertEquals(5, server.asked.size)
        assertEquals("a new start does not give it back", Fetched.Metered, fetch(packs[5], by = fetcher(store())))
        runBlocking { store.clear() }
        assertEquals("nor does clearing", Fetched.Metered, fetch(packs[5]))
        metered = false
        assertEquals("any other network does", Fetched.Here, fetch(packs[5]))
        metered = true
        store.clear()
        clock += CityFetcher.MONTH + 1
        assertEquals("and the next month", Fetched.Here, fetch(packs[0]))
    }

    private fun sidecar(e: CityEntry, size: Int): ByteArray =
        QuickPack.write(e.sha256, "table", emptyMap(), listOf("a" to bytes(size))).also { server.files["/v/${e.hosted.removeSuffix(".pack")}.quick"] = it }

    private fun fetchBeside(e: CityEntry, by: CityFetcher = fetcher) = runBlocking { by.fetchSidecar(e, QuickPack.ENDING, CityUse(e.city, setOf(e.city)), forShown = true) }

    @Test
    fun whatMakesAPackQuickLeavesItTheAllowanceItNeeds() {
        metered = true
        val e = host(bytes(2_000_000))
        sidecar(e, 3_100_000)
        assertFalse("3.1 of 5 MB, and 2 are still to come for the pack", fetchBeside(e))
        assertEquals(Fetched.Here, fetch(e))
        val light = host(bytes(1_000_000, 2), "ny")
        sidecar(light, 1_000_000)
        assertTrue(fetchBeside(light))
        assertEquals(Fetched.Here, fetch(light))
    }

    @Test
    fun whatMakesAPackQuickComesOnlyIfThereIsRoomForBoth() {
        val e = host(bytes(300_000))
        val size = sidecar(e, 200_000).size
        val tight = store(limit = 300_000L + size - 1)
        assertFalse(fetchBeside(e, fetcher(tight)))
        assertEquals(Fetched.Here, fetch(e, by = fetcher(tight)))
        assertEquals(setOf("la.1.${e.sha256}.pack"), names())
        assertTrue(fetchBeside(e, fetcher(store(limit = 300_000L + size))))
        assertEquals(300_000L + size, store.size())
    }

    @Test
    fun whatBrokeOffIsCountedToo() {
        metered = true
        val e = host(bytes(4_000_000))
        server.ranges = false
        server.cuts += 3_000_000
        // What is left of it would do, but this host would send all of it again.
        assertEquals(Fetched.Metered, fetch(e))
        assertEquals(2, server.asked.size)
        server.ranges = true
        assertEquals("from where it broke off it does", Fetched.Here, fetch(e))
    }

    @Test
    fun aFullPhoneIsLeftAlone() {
        val e = host(bytes(100_000))
        free = CityStore.RESERVE + 99_999
        assertEquals(Fetched.NoRoom, fetch(e))
        assertTrue(server.asked.isEmpty())
        clock += CityFetcher.REST + 1
        free++
        assertEquals(Fetched.Here, fetch(e))
    }

    /** Takes [room] bytes and then none, as a full disk does. */
    private class Full(file: File, more: Boolean, private var room: Int) : OutputStream() {
        private val out = FileOutputStream(file, more)
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            val fits = minOf(room, len)
            out.write(b, off, fits)
            room -= fits
            if (fits < len) throw IOException("No space left on device")
        }

        override fun close() = out.close()
    }

    @Test
    fun aDiskThatFillsUpMeanwhileGetsItsBytesBack() {
        val b = bytes(200_000)
        val e = host(b)
        disk = { f, more -> Full(f, more, 70_000) }
        assertEquals(Fetched.NoRoom, fetch(e))
        assertEquals("nothing is left behind", emptySet<String>(), names())
        assertEquals("it is no fault of the network, so it did not try again", 1, server.asked.size)
        disk = ::FileOutputStream
        clock += CityFetcher.REST + 1
        assertEquals(Fetched.Here, fetch(e))
    }

    @Test
    fun twoWhoAskAtOnceGetOneAnswer() = runBlocking {
        val e = host(bytes(400_000))
        val all = List(8) { async(Dispatchers.Default) { fetcher.fetch(e, CityUse("la", emptySet()), true) } }.awaitAll()
        assertEquals(List(8) { Fetched.Here }, all)
        assertEquals(1, server.asked.size)
    }

    @Test
    fun twoPacksComeOneAfterTheOther() = runBlocking {
        val entries = (1..4).map { host(bytes(300_000, it), "c$it") }
        server.meanwhile = { Thread.sleep(30) }
        val all = entries.map { async(Dispatchers.Default) { fetcher.fetch(it, CityUse(null, emptySet()), false) } }.awaitAll()
        assertEquals(List(4) { Fetched.Here }, all)
        assertEquals(1, server.mostAtOnce.get())
    }

    @Test
    fun afterACancellationNothingMoreIsWritten() = runBlocking {
        val b = bytes(300_000)
        val e = host(b)
        val half = CompletableDeferred<Unit>()
        val on = CompletableDeferred<Unit>()
        server.meanwhile = { half.complete(Unit); runBlocking { on.await() } }
        val job = launch(Dispatchers.Default) { fetcher.fetch(e, CityUse("la", emptySet()), true) }
        half.await()
        // The server goes on sending while the coroutine ends. Java's own client lets nobody close what it is reading from.
        launch(Dispatchers.IO) { Thread.sleep(50); on.complete(Unit) }
        job.cancelAndJoin()
        val size = store.begun(e)
        Thread.sleep(100)
        assertEquals(size, store.begun(e))
        server.meanwhile = {}
        assertEquals("the next one goes on from there", Fetched.Here, fetcher.fetch(e, CityUse("la", emptySet()), true))
        assertArrayEquals(b, store.read(store.of("la").single()))
    }

    @Test
    fun aFileThatIsTakenAwayMeanwhileSaysNothingAboutThePack() {
        val b = bytes(300_000)
        val e = host(b)
        // The rest goes into a file that has no name any more, and no write fails.
        server.meanwhile = { while (store.begun(e) == 0) Thread.sleep(1); store.clear() }
        assertEquals(Fetched.Interrupted, fetch(e))
        assertEquals("no mark either", emptySet<String>(), names())
        server.meanwhile = {}
        assertEquals("a new start gets it", Fetched.Here, fetch(e, by = fetcher(store())))
        assertArrayEquals(b, store.read(store.of("la").single()))
    }

    @Test
    fun aLateWriterIsLockedOut() {
        val e = entry(bytes(100))
        val writer = store.Writer(e)
        writer.begin(0)
        writer.write(ByteArray(10), 10)
        writer.close()
        for (work in listOf({ writer.write(ByteArray(10), 10) }, { writer.begin(0) })) {
            val thrown = runCatching(work).exceptionOrNull()
            assertTrue("$thrown", thrown is IOException && thrown !is StorageRefused)
        }
        assertEquals(10, store.begun(e))
    }

    private val list = """{"format":1,"cities":[{"city":"la","name":"Los Angeles","version":3,"format":1,"engine":1,"bytes":5,"sha256":"${"ab".repeat(32)}","lat":34,"lon":-118.2,"km":80}]}"""

    @Test
    fun theCatalogueIsAskedForSeldomAndNotSentTwice() = runBlocking {
        server.files["/v/catalogue.json"] = list.toByteArray()
        server.tag = "\"one\""
        assertNull(fetcher.catalogue())
        fetcher.refreshCatalogue()
        assertEquals(3, fetcher.catalogue()!!["la"]!!.version)
        fetcher.refreshCatalogue()
        assertEquals(1, server.asked.size)
        clock += CityFetcher.CATALOGUE_AGE
        fetcher.refreshCatalogue()
        assertEquals(2, server.asked.size)
        assertEquals("\"one\"", server.asked[1].headers["if-none-match"])
        assertNotNull(fetcher.catalogue())
        server.files["/v/catalogue.json"] = list.replace("\"version\":3", "\"version\":4").toByteArray()
        server.tag = "\"two\""
        clock += CityFetcher.CATALOGUE_AGE
        fetcher.refreshCatalogue()
        assertEquals(4, fetcher.catalogue()!!["la"]!!.version)
        assertFalse(server.asked.any { "118" in it.path || it.headers.values.any { v -> "118" in v } })
    }

    @Test
    fun aBrokenCatalogueDoesNotReplaceAGoodOne() = runBlocking {
        server.files["/v/catalogue.json"] = list.toByteArray()
        fetcher.refreshCatalogue()
        val broken = listOf("", "<html>", list.dropLast(9), "[".repeat(200_000), list.replace("\"format\":1,\"c", "\"format\":2,\"c"), " ".repeat(CityCatalogue.MAX_BYTES) + list)
        for (b in broken) {
            server.files["/v/catalogue.json"] = b.toByteArray()
            clock += CityFetcher.CATALOGUE_AGE
            fetcher.refreshCatalogue()
            assertEquals(3, fetcher.catalogue()!!["la"]!!.version)
        }
        assertEquals(1 + broken.size, server.asked.size)
        fetcher.refreshCatalogue()
        assertEquals("and rests after a failure", 1 + broken.size, server.asked.size)
    }
}
