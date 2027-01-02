package zone.disinfo.wx.city

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.press.CityNumbers

/** What stays on the phone and what goes. */
class CityStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private var clock = 1_800_000_000_000L
    private var free = 1_000_000_000L
    private val folder by lazy { temporary.newFolder("cities") }
    private val store by lazy { CityStore(folder, 1000, { clock }, { free }) }

    private fun entry(b: ByteArray, city: String, version: Int) = CityEntry(city, city, version, 1, 1, b.size, PackKit.sha(b), null)

    /** Puts a pack of [size] bytes in, a minute after the one before. */
    private fun put(city: String, version: Int = 1, size: Int = 300): CityEntry {
        clock += 60_000
        val b = ByteArray(size) { (it + city.hashCode() + version).toByte() }
        val e = entry(b, city, version)
        store.Writer(e).use { it.begin(0); it.write(b, b.size) }
        assertEquals(Finished.Right, store.finish(e))
        return e
    }

    private fun here() = folder.list()!!.map { it.substringBefore('.') + it.substringAfter('.').substringBefore('.') }.toSet()

    @Test
    fun theLongestUnusedGoesFirst() {
        for (c in listOf("a", "b", "c")) put(c)
        clock += 60_000
        store.read(store.of("a").single())
        assertTrue(store.makeRoom(300, null, emptySet(), true))
        assertEquals(setOf("a1", "c1"), here())
    }

    @Test
    fun savedPlacesOutliveOthersAndTheShownOneAlwaysStays() {
        for (c in listOf("a", "b", "c")) put(c)
        assertTrue(store.makeRoom(300, "a", setOf("b"), true))
        assertEquals("b is older than c, but saved", setOf("a1", "b1"), here())
        assertTrue(store.makeRoom(700, "a", setOf("b"), true))
        assertEquals("there was no other way", setOf("a1"), here())
        assertFalse(store.makeRoom(701, "a", setOf("a", "b"), true))
        assertEquals(setOf("a1"), here())
    }

    @Test
    fun aPlaceThatIsOnlyAddedPushesOutNoOtherSavedOne() {
        for (c in listOf("a", "b", "c")) put(c)
        assertFalse(store.makeRoom(300, null, setOf("a", "b", "c"), false))
        assertEquals("and then nothing goes in vain", setOf("a1", "b1", "c1"), here())
        assertFalse(store.makeRoom(500, null, setOf("a", "b"), false))
        assertEquals(setOf("a1", "b1", "c1"), here())
        assertTrue(store.makeRoom(300, null, setOf("a", "b"), false))
        assertEquals(setOf("a1", "b1"), here())
    }

    @Test
    fun aReplacedVersionGoesBeforeAnythingElse() {
        put("b")
        put("a", 1)
        put("a", 2)
        assertTrue(store.makeRoom(200, null, setOf("a"), true))
        assertEquals(setOf("b1", "a2"), here())
    }

    @Test
    fun aPhoneThatIsNearlyFullCountsToo() {
        put("a")
        put("b")
        free = CityStore.RESERVE + 100
        assertTrue(store.makeRoom(300, null, emptySet(), true))
        assertEquals("one is enough", setOf("b1"), here())
        free = CityStore.RESERVE - 400
        assertFalse(store.makeRoom(300, null, emptySet(), true))
        assertEquals(setOf("b1"), here())
    }

    @Test
    fun aPackThatHasChangedOnTheDiskIsThrownAway() {
        put("a")
        val pack = store.of("a").single()
        val good = pack.file.readBytes()
        assertArrayEquals(good, store.read(pack))
        pack.file.writeBytes(good.copyOf().also { it[7]++ })
        assertNull(store.read(pack))
        assertFalse(pack.file.exists())
        put("b")
        val cut = store.of("b").single()
        cut.file.writeBytes(ByteArray(0))
        assertNull(store.read(cut))
        assertNull("gone altogether", store.read(cut))
    }

    @Test
    fun aBeginningIsNeverTakenForAPack() {
        val e = entry(ByteArray(300), "a", 1)
        store.Writer(e).use { it.begin(0); it.write(ByteArray(300), 299) }
        assertTrue(store.of("a").isEmpty())
        assertFalse(store.has(e))
        assertEquals(Finished.Short, store.finish(e))
        assertEquals("and does not stay", 0, store.begun(e))
    }

    @Test
    fun tidyingLeavesWhatIsOfUse() {
        val named = put("a", 2)
        put("a", 1)
        put("b", 1)
        put("b", 2)
        val gone = entry(ByteArray(10), "old", 1)
        for (e in listOf(named.copy(city = "a"), gone)) store.Writer(e).use { it.begin(0); it.write(ByteArray(5), 5) }
        store.condemn("old", 1, gone.sha256)
        store.keepText("catalogue.json", "x")
        store.keepText(CityStore.ALLOWANCE, "1 2")
        File(folder, "catalogue.json.tmp").writeText("half")
        store.tidy(CityCatalogue(listOf(named)), shown = "b")
        assertEquals(
            setOf("a.2.${named.sha256}.pack", "a.2.${named.sha256}.part", "catalogue.json", CityStore.ALLOWANCE) + store.of("b").map { it.file.name },
            folder.list()!!.toSet(),
        )
        assertEquals("the shown one keeps both", 2, store.of("b").size)
        store.clear()
        assertEquals(listOf(CityStore.ALLOWANCE), folder.list()!!.toList())
    }

    @Test
    fun onlyAFileOfFullLengthCanBeTheWrongOne() {
        val e = entry(ByteArray(300), "a", 1)
        assertEquals("nothing there", Finished.Short, store.finish(e))
        store.Writer(e).use { it.begin(0); it.write(ByteArray(300) { 1 }, 300) }
        assertEquals(Finished.Wrong, store.finish(e))
        assertEquals(0, store.begun(e))
    }

    @Test
    fun aFolderThatIsNotThereYetHasTheRoomOfTheDiskItWillBeOn() {
        // With the free space as the app asks for it, not a made-up one. A build needs far more than this itself.
        val missing = File(temporary.newFolder("files"), "a/cities")
        assertTrue(CityStore(missing).makeRoom(1_000_000, null, emptySet(), true))
        assertFalse(CityStore(missing, limit = Long.MAX_VALUE).makeRoom(Long.MAX_VALUE / 4, null, emptySet(), true))
        assertFalse(missing.exists())
    }

    /* What lies beside a pack */

    private fun beside(e: CityEntry, ending: String) = File(folder, "${e.city}.${e.version}.${e.sha256}$ending")

    /** Two files of [size] bytes beside the pack [e]. */
    private fun putBeside(e: CityEntry, size: Int = 100) = listOf(".quick", ".looks").forEach { beside(e, it).writeBytes(ByteArray(size)) }

    /** One that the store takes for what it is. */
    private fun quick(e: CityEntry) = QuickPack.write(e.sha256, "table", emptyMap(), emptyList())

    private fun cities() = folder.list()!!.map { it.substringBefore('.') }.sorted()

    @Test
    fun aCityGoesWithAllThatLiesBesideIt() {
        putBeside(put("a"))
        val b = put("b")
        // 800 bytes are here. 400 more are 200 too many, and a has 500.
        assertTrue(store.makeRoom(400, "b", setOf("a"), true))
        assertEquals(listOf("b"), cities())
        putBeside(b)
        put("c")
        assertFalse("b is on the screen with all its 500 bytes", store.makeRoom(501, "b", emptySet(), true))
        assertEquals(listOf("b", "b", "b", "c"), cities())
        assertTrue(store.makeRoom(500, "b", emptySet(), true))
        assertEquals(listOf("b", "b", "b"), cities())
        store.of("b").single().run { file.writeText("spoilt"); assertNull(store.read(this)) }
        assertEquals("a spoilt pack leaves nothing behind", emptyList<String>(), cities())
        putBeside(put("d"))
        store.dropCity("d")
        assertEquals(emptyList<String>(), cities())
    }

    @Test
    fun whatLiesBesideNoPackGoesFirst() {
        put("a")
        val lost = entry(ByteArray(300) { 3 }, "lost", 1)
        putBeside(lost, 300)
        assertTrue(store.makeRoom(300, null, emptySet(), true))
        assertTrue("a is the longest unused, but it is whole", "a" in cities())
        assertEquals(2, cities().size)
        assertFalse("nor does it go for the pack that it belongs to", store.makeRoom(401, "a", emptySet(), true, keep = lost))
        assertEquals(2, cities().size)
    }

    @Test
    fun aSidecarAsksForRoomAsAPackDoes() {
        val shown = put("shown", size = 500)
        val size = quick(shown).size
        fun keep(e: CityEntry, evenSaved: Boolean = true) = store.keepSidecar(e, ".quick", quick(e), CityUse("shown", setOf("saved")), evenSaved)
        val large = entry(ByteArray(501 - size), "large", 1)
        assertFalse("its pack is still to come and would not fit any more", keep(large))
        assertTrue(keep(entry(ByteArray(500 - size), "fits", 1)))
        store.dropCity("fits")
        put("saved", size = 500)
        assertFalse("somebody saved that", keep(shown, evenSaved = false))
        assertEquals(listOf("saved", "shown"), cities())
        assertTrue(keep(shown))
        assertEquals(listOf("shown", "shown"), cities())
        store.dropCity("shown")
        val other = put("other")
        free = CityStore.RESERVE + size - 1
        assertFalse("the phone is nearly full, and its own pack does not go for it", keep(other))
        assertEquals(listOf("other"), cities())
        free++
        assertTrue(keep(other))
        val spoilt = put("spoilt")
        assertFalse(store.keepSidecar(spoilt, ".looks", quick(other), CityUse("spoilt", emptySet()), true))
        assertTrue("what is not of this pack throws nothing out", "other" in cities())
    }

    @Test
    fun whatIsJustBeingWrittenStaysAndCountsWhole() {
        put("old")
        val e = entry(ByteArray(600), "coming", 1)
        store.Writer(e).use {
            it.begin(0)
            it.write(ByteArray(600), 10)
            assertFalse(store.makeRoom(401, null, emptySet(), true))
            assertEquals(listOf("coming", "old"), cities())
            assertTrue(store.makeRoom(400, null, emptySet(), true))
            assertEquals(listOf("coming"), cities())
        }
        assertTrue("one that was given up is worth nothing", store.makeRoom(1000, null, emptySet(), true))
        assertEquals(emptyList<String>(), cities())
    }

    @Test
    fun tidyingLeavesWhatLiesBesideAPackThatStillServes() {
        val old = put("a", 1)
        putBeside(old)
        val new = entry(ByteArray(10), "a", 2)
        val lost = entry(ByteArray(11), "lost", 1)
        for (e in listOf(new, lost)) putBeside(e)
        store.tidy(CityCatalogue(listOf(new)), shown = null)
        assertEquals("the old one serves until the new one is here, and what came before its pack waits for it", listOf("a", "a", "a", "a", "a"), cities())
        put("a", 2)
        store.tidy(CityCatalogue(listOf(new)), shown = null)
        assertFalse(beside(old, ".quick").exists())
    }

    /** What lies in the repository is what a host gives. Files without anything in them, for only their length counts. */
    @Test
    fun thePhoneHasRoomForTwentyCitiesAndForAllThereAre() {
        val kit = PackKit.catalogue.entries.filter { it.kind == CityNumbers.KIND }
        fun weight(city: String, ending: String) = File(PackKit.assets, city + ending).length()
        val endings = listOf(".pack", ".quick", ".looks")
        val all = PackKit.assets.listFiles()!!.filter { it.name != CityCatalogue.FILE }.sumOf { it.length() }
        assertTrue("$all bytes", all <= CityStore.MAX_BYTES)
        val whole = CityStore(folder, now = { clock }, free = { free })
        for (i in 1..20) for (ending in endings) {
            val sha = "%064x".format(i)
            RandomAccessFile(File(folder, "city$i.1.$sha$ending"), "rw").use { it.setLength(kit.sumOf { e -> weight(e.city, ending) } / kit.size) }
        }
        assertTrue("${whole.size()} bytes", whole.makeRoom(0, "city1", emptySet(), false))
        assertEquals(60, folder.list()!!.size)
        // Somebody takes more and more of the heaviest: the one on the screen stays whole, and the limit is kept.
        val heaviest = kit.maxOf { e -> endings.sumOf { weight(e.city, it) } }
        repeat(20) { assertTrue(whole.makeRoom(heaviest * (it + 1) / 2, "city1", emptySet(), true)) }
        assertEquals(endings.size, folder.list()!!.count { it.startsWith("city1.") })
        assertTrue(whole.size() + heaviest * 10 <= CityStore.MAX_BYTES)
    }

    @Test
    fun foreignFilesAreNoPacks() {
        for (name in listOf("a.1.pack", "../x.1.${"0".repeat(64)}.pack".substringAfterLast('/').uppercase(), "a.1.${"g".repeat(64)}.pack", "a.12345678901.${"0".repeat(64)}.pack"))
            File(folder, name).writeText("x")
        for (c in listOf("a", "x", "X")) assertTrue(store.of(c).isEmpty())
    }
}
