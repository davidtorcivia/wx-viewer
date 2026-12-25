package zone.disinfo.wx.ui.city

import androidx.compose.runtime.BroadcastFrameClock
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.StripAxis

/** Forty-eight hours and the days behind them under a finger: the ways and times of the web page. */
class PageTurnTest {
    private val clock = BroadcastFrameClock()
    private var now = 0L
    private val stops: List<PageStop> = List(48) { hour(it) } + List(5) { day(70 + it * 24) }
    private val turn = PageTurn(stops)

    private fun hour(at: Int) = PageHour(at, at * 3_600_000L, "", at % 24, null, null, emptyList(), null, null, "", emptyList(), "")
    private fun day(at: Int) = PageDay(at, LocalDate.of(2026, 10, 3), "", "", null, null, null, emptyList(), null, "", emptyList(), "")

    /** Lets [millis] pass, a picture every 10 ms. */
    private suspend fun pass(millis: Int) = repeat(millis / 10) {
        repeat(4) { yield() }
        now += 10_000_000
        clock.sendFrame(now)
        repeat(4) { yield() }
    }

    private fun page(work: suspend CoroutineScope.() -> Unit) = runBlocking(clock) { work() }

    @Test
    fun hoursLieCloseAndDaysAPageApart() {
        turn.lies(412f)
        turn.drag(36 * 2.5f)
        assertEquals(2.5f, turn.place, 1e-3f)
        assertEquals(2.5f, turn.hour, 1e-3f)
        turn.show(47f)
        turn.drag(206f)
        assertEquals("half a page on, half of the first day is seen", 47.5f, turn.place, 1e-3f)
        assertEquals(206f, turn.wall(412f), .1f)
        assertEquals("between the last hour and the noon of the day", 58.5f, turn.hour, 1e-3f)
        assertTrue(turn.nearWall && !turn.onWall)
        turn.drag(206f + 402)
        assertEquals(49f, turn.place, 1e-3f)
        assertEquals(412f + 402, turn.wall(412f), .1f)
        turn.drag(1e6f)
        assertEquals(52f, turn.place, 0f)
        turn.drag(-1e6f)
        assertEquals(0f, turn.place, 0f)
    }

    @Test
    fun thrownItRunsOnAndRestsAtAWholeHour() = page {
        turn.release(this, 1f, 0f)
        pass(2600)
        assertEquals(9f, turn.place, 0f)
        turn.release(this, 9f, 9f)
        pass(2600)
        assertEquals("from the hours a throw may reach the days", true, turn.place > 47 && turn.place % 1f == 0f)
    }

    @Test
    fun laidDownBetweenTwoHoursItGoesToTheNearest() = page {
        turn.drag(36 * 1.6f)
        turn.settle(this)
        assertTrue(turn.runs)
        pass(700)
        assertEquals(2f, turn.place, 0f)
        assertFalse(turn.runs)
    }

    @Test
    fun oneStrokeIsOneDay() = page {
        turn.show(48f)
        suspend fun stroke(by: Float, speed: Float): Float {
            val from = turn.place
            turn.drag(by)
            turn.release(this, speed, from)
            pass(600)
            return turn.place
        }
        assertEquals("quick and short", 49f, stroke(40f, .6f), 0f)
        assertEquals("slow and long", 50f, stroke(140f, 0f), 0f)
        assertEquals("slow and short", 50f, stroke(60f, 0f), 0f)
        assertEquals("very hard", 52f, stroke(120f, 4f), 0f)
        assertEquals("back", 51f, stroke(-140f, -.5f), 0f)
        turn.show(48f)
        assertEquals("back to the last hour", 47f, stroke(-140f, -.5f), 0f)
    }

    @Test
    fun aHandStopsWhatRuns() = page {
        turn.travel(this, 30)
        pass(500)
        turn.hold()
        val there = turn.place
        assertTrue("$there", there > 1 && there < 29)
        pass(300)
        assertEquals(there, turn.place, 0f)
        turn.travel(this, 30)
        pass(1400)
        assertEquals(30f, turn.place, 0f)
        assertFalse(turn.step(this, 99))
        assertTrue(turn.step(this, 1))
        pass(300)
        assertEquals(31, turn.stop)
    }

    @Test
    fun theStripHasItsOwnScale() = page {
        turn.strip(StripAxis.x(12.25f))
        assertEquals(12.25f, turn.hour, .01f)
        turn.releaseStrip(this, 0f)
        pass(700)
        assertEquals(12f, turn.place, 0f)
        turn.releaseStrip(this, 1f)
        pass(1000)
        assertEquals("260 dp at 16 an hour", 28f, turn.place, 0f)
        turn.strip(StripAxis.x(70f))
        assertEquals(48f, turn.place, .01f)
        assertEquals(49, turn.stopAt(83f))
        assertEquals(48, turn.stopAt(81f))
    }

    @Test
    fun withoutMotionOnlyWholeStopsAreSeen() = page {
        turn.still = true
        turn.drag(36 * 1.4f)
        assertEquals(1f, turn.place, 0f)
        turn.drag(36 * .2f)
        assertEquals("the finger's way is not lost", 2f, turn.place, 0f)
        turn.release(this, 3f, 0f)
        pass(50)
        assertEquals("and nothing runs on", 2f, turn.place, 0f)
        turn.travel(this, 20)
        pass(20)
        assertEquals(20f, turn.place, 0f)
        turn.nod(this)
        pass(500)
        assertEquals(20f, turn.place, 0f)
    }

    @Test
    fun onceItShowsThatItCanBeTurned() = page {
        turn.nod(this)
        pass(900)
        assertEquals(22f / 36, turn.place, .02f)
        pass(1300)
        assertEquals(0f, turn.place, 0f)
    }

    @Test
    fun aLonePresentHourStaysWhereItIs() = page {
        val alone = PageTurn(stops.take(1))
        alone.drag(300f)
        alone.release(this, 3f, 0f)
        pass(400)
        assertEquals(0f, alone.place, 0f)
        assertFalse(alone.onWall || alone.nearWall || alone.step(this, 1))
    }
}
