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
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
