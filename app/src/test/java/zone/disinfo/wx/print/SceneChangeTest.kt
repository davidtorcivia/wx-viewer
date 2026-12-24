package zone.disinfo.wx.print

import android.graphics.Bitmap
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.ImageBitmapConfig
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal

/** How a city takes the place of the river, and the river that of a city. */
class SceneChangeTest {
    private class Scene(val picture: ImageBitmap?) : SceneSource {
        var closed = 0
        override fun still(hour: Float) = 0
        override fun still(number: Int): Bitmap? = null
        override fun press(worker: Executor, wake: () -> Unit): ScenePress = error("not here")
        override fun close() {
            closed++
        }
    }

    private object Picture : ImageBitmap {
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val config = ImageBitmapConfig.Argb8888
        override val hasAlpha = false
        override val height = 1
        override val width = 1
        override fun prepareToDraw() = Unit
        override fun readPixels(buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int) = Unit
    }

    private val river = Scene(Picture)
    private val city = Scene(Picture)
    private val change = SceneChange(river) { (it as Scene).picture }
    private val clock = BroadcastFrameClock()
    private var now = 0L

    /** Lets [frames] pictures of the page pass, 50 ms apart. */
    private suspend fun frames(frames: Int) = repeat(frames) {
        Snapshot.sendApplyNotifications()
        repeat(5) { yield() }
        now += 50_000_000
        clock.sendFrame(now)
        repeat(5) { yield() }
    }

    private fun page(work: suspend CoroutineScope.() -> Unit) = runBlocking(clock) { work() }

    private fun CoroutineScope.to(scene: SceneSource?): Job = launch { change.to(scene, true) }

    @Test
    fun theRiverStaysUntilThePictureOfTheCityCoversIt() = page {
        change.state = LiveLoop.State.Live
        val job = to(city)
        frames(5)
        assertSame(river, change.shown)
        assertTrue("${change.strength.value}", change.strength.value > 0 && change.strength.value < 1)
        frames(15)
        assertSame("covered now, so the windows change", city, change.shown)
        assertEquals(1f, change.strength.value, 0f)
        frames(40)
        assertEquals("the picture stays as long as the city does not print", 1f, change.strength.value, 0f)
        change.state = LiveLoop.State.Live
        frames(20)
        assertNull(change.cover)
        assertTrue(job.isCompleted)
        assertEquals(0, river.closed + city.closed)
    }

    @Test
    fun aCityThatCannotPrintKeepsItsPicture() = page {
        to(city)
        frames(20)
        change.state = LiveLoop.State.Refused("old chip")
        frames(20)
        // The scene itself shows its finished picture then.
        assertSame(city, change.shown)
        assertNull(change.cover)
    }

    @Test
    fun aCityIsClosedWhenItHasGoneAndTheRiverNever() = page {
        to(city)
        frames(20)
        change.state = LiveLoop.State.Live
        frames(20)
        to(null)
        frames(5)
        assertEquals("still under the picture that comes", 0, city.closed)
        frames(20)
        assertSame(river, change.shown)
        assertEquals(1, city.closed)
        change.state = LiveLoop.State.Live
        frames(20)
        change.close()
        assertEquals(0, river.closed)
    }

    @Test
    fun aCityThatWasStoppedOnItsWayIsClosedAndThePictureGoes() = page {
        change.state = LiveLoop.State.Live
        val job = to(city)
        frames(5)
        job.cancelAndJoin()
        assertEquals(1, city.closed)
        assertSame(river, change.shown)
        to(null)
        frames(20)
        assertNull(change.cover)
        assertEquals(1, city.closed)
    }

    @Test
    fun aCityWhosePictureCannotBeReadIsClosedAndNothingChanges() = page {
        val fault = PackRefused(Refusal.Damaged, "part first")
        val change = SceneChange(river) { throw fault }
        assertSame(fault, runCatching { change.to(city, true) }.exceptionOrNull())
        assertEquals(1, city.closed)
        assertSame(river, change.shown)
        assertNull(change.cover)
    }

    @Test
    fun aWideWindowShowsAWholeSheetAndATallOneIsFilled() {
        // Both the scene and the picture that comes in over it take their place from this one function.
        assertEquals(369.5f, sheetWidth(1280f, 800f), .05f)
        assertEquals("a phone on its side", 190.3f, sheetWidth(892f, 412f), .05f)
        assertEquals("an unfolded one", 388.4f, sheetWidth(673f, 841f), .05f)
        for ((w, h) in listOf(412f to 892f, 360f to 640f, 411f to 731f)) assertEquals(w, sheetWidth(w, h), 0f)
    }

    @Test
    fun leavingTheScreenClosesTheCity() = page {
        to(city)
        frames(20)
        change.close()
        assertEquals(1, city.closed)
        coroutineContext[Job]!!.children.forEach { it.cancel() }
    }

    @Test
    fun aCityWithoutAPictureComesAtOnce() = page {
        val bare = Scene(null)
        to(bare)
        frames(2)
        assertSame(bare, change.shown)
        assertNull(change.cover)
    }

    @Test
    fun withoutMotionNothingFades() = page {
        launch { change.to(city, false) }
        frames(1)
        assertSame(city, change.shown)
        change.state = LiveLoop.State.Live
        frames(2)
        assertNull(change.cover)
    }

    @Test
    fun whoWaitsShowsNothingUntilItIsKnownWhatComes() = page {
        val first = SceneChange(river, waits = true) { (it as Scene).picture }
        val job = launch { first.to(city, true) }
        assertTrue(first.waiting)
        frames(1)
        assertFalse(first.waiting)
        assertSame("the river was never begun, and nothing comes in softly over nothing", city, first.shown)
        assertEquals(1f, first.strength.value, 0f)
        first.standing = true
        frames(2)
        assertNull("the city's own picture stands there now", first.cover)
        assertTrue(job.isCompleted)
        val back = launch { first.to(null, false) }
        frames(3)
        assertEquals(1, city.closed)
        first.state = LiveLoop.State.Live
        frames(3)
        assertTrue(back.isCompleted)
    }

    @Test
    fun whoWaitsGetsTheRiverIfNoCityComes() = page {
        val first = SceneChange(river, waits = true) { (it as Scene).picture }
        first.to(null, true)
        assertFalse(first.waiting)
        assertSame(river, first.shown)
        assertNull(first.cover)
        val broken = SceneChange(river, waits = true) { throw PackRefused(Refusal.Damaged, "first") }
        try {
            broken.to(city, true)
        } catch (_: PackRefused) {
        }
        assertTrue("the next best may still come", broken.waiting)
        assertEquals(1, city.closed)
        broken.to(null, true)
        assertSame(river, broken.shown)
    }
}
