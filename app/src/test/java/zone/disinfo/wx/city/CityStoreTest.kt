package zone.disinfo.wx.city

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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

    @Test
    fun foreignFilesAreNoPacks() {
        for (name in listOf("a.1.pack", "../x.1.${"0".repeat(64)}.pack".substringAfterLast('/').uppercase(), "a.1.${"g".repeat(64)}.pack", "a.12345678901.${"0".repeat(64)}.pack"))
            File(folder, name).writeText("x")
        for (c in listOf("a", "x", "X")) assertTrue(store.of(c).isEmpty())
    }
}
