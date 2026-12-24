package zone.disinfo.wx.print

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page under a finger: the way and the times of the web page. */
class HourSwipeTest {
    private val clock = BroadcastFrameClock()
    private var now = 0L
    private val swipe = HourSwipe(47, 10f).apply { way = 36f; density = 2f }

    /** Lets [millis] pass, a picture every 10 ms. */
    private suspend fun pass(millis: Int) = repeat(millis / 10) {
        repeat(4) { yield() }
        now += 10_000_000
        clock.sendFrame(now)
        repeat(4) { yield() }
    }

    private fun page(work: suspend CoroutineScope.() -> Unit) = runBlocking(clock) { work() }

    @Test
    fun theLaws() {
        assertEquals(36f, SwipeLaw.hour(412f), 1e-3f)
        assertEquals(31.456f, SwipeLaw.hour(360f), 1e-3f)
        assertEquals("a tablet's hours are no wider", 39.6f, SwipeLaw.hour(1000f), 1e-3f)
        assertEquals(listOf(316f, 378f, 620f), listOf(1f, 26f, 200f).map(SwipeLaw::rest))
        assertEquals(listOf(0f, .875f, 1f), listOf(0f, .5f, 1f).map(SwipeLaw::ease))
        assertEquals("a throw of 1 dp a ms goes 323 dp", 322.8f, SwipeLaw.thrown(1f, 9999f), .1f)
    }

    @Test
    fun itFollowsTheHandAndStopsAtBothEnds() {
        swipe.dispatchRawDelta(-36f)
        assertEquals("72 pixels an hour, to the left is later", 10.5f, swipe.hour, 1e-4f)
        swipe.dispatchRawDelta(1e6f)
        assertEquals(0f, swipe.hour, 0f)
        swipe.dispatchRawDelta(-1e6f)
        assertEquals(47f, swipe.hour, 0f)
        swipe.dispatchRawDelta(72f)
        assertEquals("and comes back at once", 46f, swipe.hour, 1e-4f)
    }

    @Test
    fun laidDownItGoesToTheNearestHour() = page {
        swipe.dispatchRawDelta(-44f)
        val job = launch { swipe.release(-100f) }
        pass(150)
        assertTrue("${swipe.hour}", swipe.hour > 10.62f && swipe.hour < 11f && swipe.moving)
        pass(400)
        assertEquals(11f, swipe.hour, 0f)
        assertTrue(job.isCompleted)
        assertFalse(swipe.moving)
    }

    @Test
    fun thrownItRunsOnAndRestsAtAWholeHour() = page {
        // 1 dp a millisecond: nine hours.
        val job = launch { swipe.release(-2000f) }
        pass(400)
        assertEquals(10 + 322.8f * .708f / 36, swipe.hour, .4f)
        pass(2000)
        assertEquals(19f, swipe.hour, 0f)
        assertTrue(job.isCompleted)
    }

    @Test
    fun aFingerHoldsWhatRuns() = page {
        val job = launch { swipe.release(-4000f) }
        pass(200)
        val touch = launch { swipe.drag { dragBy(0f) } }
        pass(20)
        val held = swipe.hour
        assertTrue(held > 11f)
        pass(500)
        assertEquals(held, swipe.hour, 0f)
        job.cancelAndJoin()
        touch.join()
    }

    @Test
    fun withoutMotionThereAreOnlyWholeHours() = page {
        swipe.still = true
        swipe.dispatchRawDelta(-20f)
        assertEquals(10f, swipe.hour, 0f)
        swipe.dispatchRawDelta(-20f)
        assertEquals("the hand is not forgotten", 11f, swipe.hour, 0f)
        launch { swipe.release(-9000f) }.join()
        assertEquals("and nothing runs on", 11f, swipe.hour, 0f)
        launch { swipe.go(20) }.join()
        assertEquals(20f, swipe.hour, 0f)
    }
}
