package zone.disinfo.wx.print

import android.graphics.Bitmap
import androidx.compose.runtime.snapshots.Snapshot
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.CityFetcher
import zone.disinfo.wx.city.CityNetwork
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.PackServer
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.dress.Dress
import zone.disinfo.wx.dress.DressBase
import zone.disinfo.wx.dress.DressKind
import zone.disinfo.wx.dress.Dresses
import zone.disinfo.wx.dress.PageDress
import zone.disinfo.wx.dress.PageHours

/** A pack that opens may still be broken inside. Then the next best one comes, in the end the river, and never a crash. */
class CitySceneTest {
    @get:Rule val temporary = TemporaryFolder()

    private val server = PackServer()
    private val scope = CoroutineScope(Job() + Dispatchers.IO)
    private val place = Place("p", "West", 34.0, -118.0)
    private val store by lazy { CityStore(temporary.newFolder("cities"), free = { 1_000_000_000L }) }

    @After
    fun stop() {
        scope.cancel()
        server.close()
    }

    /** Its first words are its first picture, which is read when it is to come in. */
    private inner class Scene(val pack: CityPack) : SceneSource {
        var closed = 0
        override fun still(hour: Float) = pack.text("numbers").length
        override fun still(number: Int): Bitmap? = null
        override fun press(worker: Executor, wake: () -> Unit) = object : ScenePress {
            override fun open() = Unit
            override fun work(): Boolean = pack.text("place").isEmpty()
            override fun print(hour: Float, step: Int, width: Int, height: Int) = true
            override fun spare() = Unit
        }

        override fun close() {
            closed++
            pack.close()
        }
    }

    private object River : SceneSource {
        override fun still(hour: Float) = 0
        override fun still(number: Int): Bitmap? = null
        override fun press(worker: Executor, wake: () -> Unit): ScenePress = error("not here")
        override fun close() = error("The river is never closed")
    }

    private val made = mutableListOf<Scene>()
    private val threads = mutableListOf<Thread>()
    private var make: (CityPack) -> SceneSource? = { p -> Scene(p).also { synchronized(made) { made += it } } }
    private val engine = SceneEngine { synchronized(threads) { threads += Thread.currentThread() }; make(it) }
    private val change = SceneChange(River) { s -> withContext(Dispatchers.IO) { s.still(s.still(0f)) }.let { null } }

    /** A pack of two parts, [spoilt] one of which has another checksum than its bytes. */
    private fun pack(version: Int, spoilt: String? = null) = PackKit.pack(PackKit.words("numbers", "v$version"), PackKit.words("place", "all"), city = "west", version = version) {
        val parts = getJSONArray("sections")
        for (i in 0 until parts.length()) parts.getJSONObject(i).let { if (it.getString("id") == spoilt) it.put("crc", 1) }
    }

    private fun catalogue(b: ByteArray, version: Int) =
        """{"format":1,"cities":[{"city":"west","version":$version,"format":1,"engine":1,"bytes":${b.size},"sha256":"${PackKit.sha(b)}","lat":34,"lon":-118,"km":80}]}""".toByteArray()

    private fun cities(built: ByteArray, hosted: ByteArray? = null): Cities {
        val files = mapOf("catalogue.json" to catalogue(built, 1), "west.pack" to built)
        if (hosted != null) {
            server.files["/catalogue.json"] = catalogue(hosted, 2)
            server.files["/west.2.${PackKit.sha(hosted).take(12)}.pack"] = hosted
        }
        val fetcher = if (hosted == null) null else CityFetcher("https://packs.test", store, object : CityNetwork {
            override fun isOnline() = true
            override fun isMetered() = false
        }, server.client(), pause = {})
        return Cities({ files[it]?.inputStream() ?: throw FileNotFoundException(it) }, store, fetcher, scope)
    }

    private suspend fun until(what: String, true_: () -> Boolean) = try {
        withTimeout(20_000) {
            while (!true_()) {
                Snapshot.sendApplyNotifications()
                delay(5)
            }
        }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("never: $what; ${made.map { it.pack.version }}, shown ${change.shown}", e)
    }

    /** Follows the place while [work] runs; whatever comes out of it fails the test, as it would end the screen. */
    private fun on(cities: Cities, work: suspend CoroutineScope.() -> Unit) = runBlocking {
        val job = launch { CityScene(change, cities, engine).follow(place) { false } }
        work()
        job.cancelAndJoin()
    }

    private fun closed() = made.map { it.closed }

    @Test
    fun aSoundCityIsShownAndTheEngineWorksElsewhere() = on(cities(pack(1))) {
        until("the city") { change.shown !== River }
        assertEquals(1, made.single().pack.version)
        assertNotSame(Thread.currentThread(), threads.single())
        assertEquals(listOf(0), closed())
        change.close()
        assertEquals(listOf(1), closed())
    }

    /** The press of the cities asks for the dress whenever it opens a pack; the page has it open one again when it is to wear another. */
    @Test
    fun theCityIsOpenedAgainForADressOnlyWhenThePageTurns() {
        val b = pack(1)
        val d = ByteArray(1000) { it.toByte() }
        val list = """{"format":1,"serial":1,"dresses":[{"place":"west","kind":"city","day":"halloween","on":[{"on":"10-31"}],"over":"${PackKit.sha(b)}","bytes":1000,"sha256":"${PackKit.sha(d)}","version":1}]}"""
        val files = mapOf("dresses.json" to list.toByteArray(), "west-halloween.dress" to d)
        val dresses = Dresses({ files[it]?.inputStream() ?: throw FileNotFoundException(it) }, CityStore(temporary.newFolder("dresses"), ending = ".dress"), null, scope)
        val zone = java.time.ZoneId.of("America/Los_Angeles")
        val page = PageDress(dresses, PageHours(java.time.ZonedDateTime.of(2027, 10, 30, 20, 0, 0, 0, zone).toInstant().toEpochMilli(), zone))
        val given = java.util.concurrent.CopyOnWriteArrayList<Dress?>()
        val dressing = SceneEngine { pack -> Scene(pack).also { given += page.wear(DressBase(DressKind.City, pack.city, pack.sha256)); synchronized(made) { made += it } } }
        val cities = cities(b)
        runBlocking {
            val job = launch { CityScene(change, cities, dressing, page).follow(place) { false } }
            until("the city of every day") { change.shown !== River }
            assertEquals(listOf(null), given.toList())
            dresses.keep(true)
            delay(50)
            assertEquals("not by itself", 1, given.size)
            assertTrue(page.isAnother())
            page.turn()
            until("the dressed one") { given.size == 2 && closed() == listOf(1, 0) }
            assertEquals(listOf(false, true), listOf(3.9, 4.0).map(page.kept(page.hours)))
            assertEquals(1000, given[1]!!.read().size)
            job.cancelAndJoin()
        }
    }

    @Test
    fun aBrokenFirstPictureLeavesTheRiver() {
        val cities = cities(pack(1, "numbers"))
        on(cities) {
            until("it was refused") { cities.arrived.value == 1 }
            delay(100)
            assertSame(River, change.shown)
            assertEquals("once, and closed", listOf(true), closed().map { it >= 1 })
        }
    }

    @Test
    fun aBrokenFetchedPackGivesWayToTheBuiltInOneAndIsNotFetchedAgain() {
        val cities = cities(pack(1), pack(2, "numbers"))
        on(cities) {
            until("the built-in one") { change.shown !== River }
            cities.look(place, emptyList())
            until("the fetched one was tried") { made.size == 3 }
            until("the built-in one is back") { change.shown !== River && made[2].closed == 0 }
            assertEquals(listOf(1, 2, 1), made.map { it.pack.version })
            until("the old ones are gone") { made[0].closed == 1 && made[1].closed >= 1 }
            until("it is off the disk") { store.of("west").isEmpty() }
            val asked = server.asked.size
            cities.look(place, emptyList())
            delay(200)
            assertEquals(asked, server.asked.size)
        }
    }

    @Test
    fun aPackThatBreaksUnderThePressGivesWayToo() {
        val cities = cities(pack(1, "place"))
        on(cities) {
            until("the city") { change.shown !== River }
            val press = change.shown.press({ it.run() }) {}
            press.open()
            assertThrows(ChipRefused::class.java) { press.work() }
            change.state = LiveLoop.State.Refused("broken")
            until("the river") { change.shown === River }
            assertEquals(listOf(1), closed())
        }
    }

    @Test
    fun anEngineThatRefusesLeavesTheRiverAndNoPackOpen() {
        var tries = 0
        var pack: CityPack? = null
        for (what in listOf(PackRefused(Refusal.Missing, "no such part"), PackRefused(Refusal.Big, "no room"), IOException("disk"), null)) {
            make = { pack = it; tries++; if (what != null) throw what else null }
            tries = 0
            on(cities(pack(1))) {
                until("$what") { tries > 0 }
                delay(100)
                assertSame(River, change.shown)
                assertEquals("$what", 1, tries)
                assertEquals(Refusal.Closed, assertThrows(PackRefused::class.java) { pack!!.text("numbers") }.why)
            }
        }
    }

    @Test
    fun aSceneThatIsMadeTooLateIsClosed() {
        val begun = CountDownLatch(1)
        val on = CountDownLatch(1)
        val usual = make
        make = { begun.countDown(); on.await(20, TimeUnit.SECONDS); usual(it) }
        runBlocking {
            val job = launch { CityScene(change, cities(pack(1)), engine).follow(place) { false } }
            until("the engine is at it") { begun.count == 0L }
            job.cancel()
            on.countDown()
            job.join()
            assertEquals(listOf(true), closed().map { it >= 1 })
            assertSame(River, change.shown)
        }
    }

    @Test
    fun whateverCallFindsTheFaultIsToldAndThePressKnowsOnlyTheChip() {
        val fault = PackRefused(Refusal.Damaged, "part x")
        val told = mutableListOf<PackRefused>()
        var what: Exception = fault
        val bad = PackScene(object : SceneSource {
            override fun still(hour: Float): Int = throw what
            override fun still(number: Int): Bitmap = throw what
            override fun press(worker: Executor, wake: () -> Unit) = object : ScenePress {
                override fun open() = throw what
                override fun work(): Boolean = throw what
                override fun print(hour: Float, step: Int, width: Int, height: Int): Boolean = throw what
                override fun spare() = throw what
            }
        }, told::add)
        val press = bad.press({}) {}
        val calls = listOf({ press.open() }, { press.work() }, { press.print(0f, 0, 1, 1) }, { press.spare() })
        for (call in calls) assertTrue(assertThrows(ChipRefused::class.java) { call() }.message!!.contains("part x"))
        for (call in listOf({ bad.still(0f) }, { bad.still(0) })) assertSame(fault, assertThrows(PackRefused::class.java) { call() })
        assertEquals(6, told.size)
        what = IOException("disk")
        for (call in calls) assertThrows(ChipRefused::class.java) { call() }
        assertEquals("another fault is not the pack's", 6, told.size)
        assertFalse(told.any { it !== fault })
        assertThrows(ChipRefused::class.java) {
            PackScene(object : SceneSource {
                override fun still(hour: Float) = 0
                override fun still(number: Int): Bitmap? = null
                override fun press(worker: Executor, wake: () -> Unit): ScenePress = throw fault
            }, told::add).press({}) {}
        }
    }
}
