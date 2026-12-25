package zone.disinfo.wx.city.press

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import zone.disinfo.wx.city.Cities
import zone.disinfo.wx.city.CityPack
import zone.disinfo.wx.city.CityStore
import zone.disinfo.wx.city.PackKit
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.print.CityScene
import zone.disinfo.wx.print.SceneChange
import zone.disinfo.wx.print.SceneEngine
import zone.disinfo.wx.print.ScenePress
import zone.disinfo.wx.print.SceneSource

/** Five of the cities that are in the app were drawn for another press. The engine says so at once, and the river stays. */
class CityEngineTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun never(): Nothing = throw AssertionError("nothing of this is needed to say no")

    private val stock = object : PressStock {
        override fun grain() = never()
        override fun clouds() = never()
        override fun hairs(seed: Int) = never()
    }
    private val pictures = object : PictureCase {
        override fun read(file: ByteArray) = never()
        override fun bitmap(file: ByteArray) = never()
        override fun bitmap(picture: Pixels) = never()
        override fun file(picture: Pixels) = never()
    }
    private val page = CityPage().apply { measure = CityPage.Measure { _, _ -> never() } }
    private var asked = 0
    private val engine = CityEngine(page, null, stock, { never() }, pictures, { never() })
    private val counting = SceneEngine { asked++; engine.scene(it) }

    private object River : SceneSource {
        override fun still(hour: Float) = 0
        override fun still(number: Int): Bitmap? = null
        override fun press(worker: java.util.concurrent.Executor, wake: () -> Unit): ScenePress = error("not here")
        override fun close() = error("The river is never closed")
    }

    private val packs = PackKit.assets.listFiles { f -> f.name.endsWith(".pack") && f.name != "door.pack" }!!.sortedBy { it.name }

    @Test
    fun theOlderCitiesAreRefusedBeforeAnythingOfThemIsRead() {
        assertEquals(listOf("atl", "aug", "la", "ny", "river"), packs.map { it.name.removeSuffix(".pack") })
        for (file in packs) {
            // Whatever comes after the table is spoilt: reading any of it would be found out.
            val bytes = file.readBytes()
            val table = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
            bytes.fill(0, 32 + table)
            val pack = CityPack.open(bytes)
            assertNull(file.name, engine.scene(pack))
            assertNull(page.view)
            assertThrows(PackRefused::class.java) { pack.sheets(listOf(pack.parts.first { it.sheets.isNotEmpty() }.id)) {} }
        }
    }

    @Test
    fun theRiverStaysAtEachOfTheirPlaces() = runBlocking {
        val cities = Cities({ File(PackKit.assets, it).inputStream() }, CityStore(temporary.newFolder(), free = { 1_000_000_000L }), null, CoroutineScope(Job()))
        for ((lat, lon) in listOf(33.749 to -84.388, 33.474 to -81.975, 34.052 to -118.244, 40.713 to -74.006)) {
            asked = 0
            val change = SceneChange(River, waits = true) { null }
            val job = launch { CityScene(change, cities, counting).follow(Place("p", "p", lat, lon)) { false } }
            withTimeout { change.waiting }
            assertEquals(1, asked)
            assertSame(River, change.shown)
            assertEquals("and nobody is blamed for it", 0, cities.arrived.value)
            job.cancelAndJoin()
        }
    }

    private suspend fun withTimeout(isOn: () -> Boolean) = kotlinx.coroutines.withTimeout(20_000) { while (isOn()) delay(5) }

    @Test
    fun aKitPackWithoutNumbersIsRefusedAndNotTakenForAnOldOne() {
        val pack = CityPack.open(PackKit.pack(PackKit.words("other", "x"), city = "west") { put("kind", CityNumbers.KIND) })
        assertEquals(Refusal.Missing, assertThrows(PackRefused::class.java) { engine.scene(pack) }.why)
    }
}
