package zone.disinfo.wx.ui.land

import androidx.compose.runtime.BroadcastFrameClock
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HOUR = 3_600_000L
private const val ORIGIN = 1_790_000_000_000L / HOUR * HOUR

class LandDragTest {
    private fun land(hours: Int = 49, past: Int = 0, origin: Long = ORIGIN) = LandForecast(
        origin = origin,
        stepMillis = HOUR,
        zone = ZoneId.of("UTC"),
        hours = List(past + hours) {
            val start = origin + (it - past) * HOUR
            // Of the hours that are over only the first has a reading.
            val known = it == 0 || it >= past
            LandHour(start, start + HOUR, tempF = if (known) LandValue(60.0, if (it < past) LandSource.Station else LandSource.Hourly) else LandValue.Unknown)
        },
        days = emptyList(), station = null, observation = null, hoursBuilding = false, daysBuilding = false,
    )

    private val state = WeatherTimeState()

    private fun drag(land: LandForecast = land(), now: Long = ORIGIN + 40 * 60_000) = LandDrag(state, land, now)

    private fun LandDrag.hours() = (time - ORIGIN) / HOUR.toDouble()

    /** Runs [work] with frames of 1/60 s and gives the hour that was seen in each; [between] comes before the frame of this number. */
    private fun frames(drag: LandDrag, between: (Int) -> Unit = {}, work: suspend () -> Unit): List<Double> = runBlocking {
        val clock = BroadcastFrameClock()
        val seen = mutableListOf<Double>()
        val job = CoroutineScope(coroutineContext + Job() + clock + Dispatchers.Unconfined).launch { work() }
        var t = 0L
        while (job.isActive) {
            between(seen.size)
            clock.sendFrame(t.also { t += 16_666_667 })
            yield()
            seen += drag.hours()
            check(seen.size < 2000) { "never rests" }
        }
        seen
    }

    @Test
    fun aHandMovesTheLandAndTheStateFollowsItsNearestStop() {
        val drag = drag()
        assertEquals("begins at the hour that runs now", 0.0, drag.hours(), 1e-6)
        // 28 units are an hour; to the left is later.
        drag.dispatchRawDelta(-14.5f)
        assertEquals(.518, drag.hours(), .001)
        assertEquals(ORIGIN + HOUR, state.picked)
        drag.dispatchRawDelta(1f)
        assertNull("now follows the clock", state.picked)
        drag.dispatchRawDelta(500f)
        assertEquals("nothing lies before the first stop", 0.0, drag.hours(), 1e-6)
        drag.dispatchRawDelta(-1e6f)
        assertEquals(48.0, drag.hours(), 1e-6)
        assertEquals(48, drag.stop)
        assertEquals(48, drag.last)
    }

    @Test
    fun letGoItComesToRestAtTheNearestStop() {
        val drag = drag()
        drag.dispatchRawDelta(-28 * 5.3f)
        val seen = frames(drag) { drag.release(0f) }
        assertEquals(5.0, seen.last(), 1e-6)
        assertEquals(ORIGIN + 5 * HOUR, state.picked)
        assertTrue("never swings past", seen.all { it >= 5 - 1e-6 })
        assertTrue("within a second: ${seen.size}", seen.size < 75)
        assertTrue("and then it is done", seen.count { abs(it - 5) < 1e-9 } <= 2)
        assertFalse(drag.moving)
    }

    @Test
    fun aThrowGoesOnAtItsSpeedAndNeverJumps() {
        val drag = drag()
        drag.dispatchRawDelta(-28f * 3)
        val speed = 420f
        val seen = frames(drag) { drag.release(-speed) }
        // 420 units a second carry it 100 units, which is about three and a half hours.
        assertEquals(7.0, seen.last(), 1.01)
        assertEquals("rests at a stop", 0.0, seen.last() % 1, 1e-6)
        val steps = seen.zipWithNext { a, b -> b - a }
        assertTrue("always onwards", steps.all { it >= -1e-6 })
        assertTrue("no faster than it was thrown", steps.max() <= speed / 60 / 28 * 1.05)
        assertTrue("fast at first", steps.first { it > 0 } > speed / 60 / 28 * .8)
        assertEquals(seen.last(), (state.picked!! - ORIGIN) / HOUR.toDouble(), 1e-6)
    }

    @Test
    fun aHardThrowEndsAtTheLastStop() {
        val drag = drag()
        drag.dispatchRawDelta(-28f * 42)
        val seen = frames(drag) { drag.release(-1e6f) }
        assertEquals(48.0, seen.last(), 1e-6)
        assertTrue(seen.max() <= 48.0)
    }

    @Test
    fun aGlideSettlesFromAnyThrow() {
        for (speed in listOf(-860.0, -200.0, 0.0, 5.0, 860.0)) {
            val to = speed / 4.2
            val g = LandGlide(0.0, to, speed)
            assertEquals(0.0, g.at(0.0), 1e-9)
            assertEquals("keeps its speed", speed, (g.at(1e-6) - g.at(0.0)) / 1e-6, abs(speed) * .001 + .01)
            var t = 0.0
            while (!g.rests(t)) t += 1 / 60.0
            assertEquals(to, g.at(t), .05)
            assertTrue("$speed rests after $t s", t < 1.8)
        }
    }

    @Test
    fun twoQuickStepsAreTwoHours() {
        val drag = drag()
        val seen = frames(drag) {
            // As a screen reader asks: each call for itself, the second while the first still glides.
            coroutineScope { repeat(2) { launch { drag.go(drag.stop + 1) } } }
        }
        assertEquals(2.0, seen.last(), 1e-6)
        assertEquals(ORIGIN + 2 * HOUR, state.picked)
        frames(drag) { drag.go(0) }
        assertNull(state.picked)
        frames(drag) { drag.go(-4) }
        assertEquals(0, drag.stop)
    }

    @Test
    fun withLessMotionThereAreOnlyWholeStops() {
        val drag = drag().apply { still = true }
        drag.dispatchRawDelta(-28 * 5.3f)
        assertEquals(5.0, drag.hours(), 1e-6)
        assertTrue("no glide", frames(drag) { drag.release(-800f) }.size <= 1)
        assertEquals("and no throw", 5.0, drag.hours(), 1e-6)
        frames(drag) { drag.go(6) }
        assertEquals(6.0, drag.hours(), 1e-6)
    }

    @Test
    fun somebodyElseMayMoveTheState() {
        val drag = drag()
        state.pick(ORIGIN + 9 * HOUR)
        val seen = frames(drag) { drag.follow() }
        assertTrue("glides there", seen.size > 10)
        assertEquals(9.0, seen.last(), 1e-6)
        state.followNow()
        assertEquals(0.0, frames(drag) { drag.follow() }.last(), 1e-6)
        // What the drag itself wrote does not pull the land back.
        drag.dispatchRawDelta(-28 * 4.3f)
        frames(drag) { drag.follow() }
        assertEquals(4.3, drag.hours(), 1e-3)
    }

    @Test
    fun aNewForecastKeepsTheMoment() {
        val drag = drag()
        frames(drag) { drag.go(7) }
        drag.update(land(past = 3), ORIGIN + 50 * 60_000)
        assertEquals(7.0, drag.hours(), 1e-6)
        assertEquals(10, drag.stop)
        assertEquals(ORIGIN + 7 * HOUR, state.picked)
    }

    /** The hour that runs now is over while the land moves: the new forecast begins one hour later. */
    private fun LandDrag.nextHour() = update(land(past = 1, origin = ORIGIN + HOUR), ORIGIN + HOUR + 1000)

    @Test
    fun aNewForecastOnTheWayDoesNotMoveTheStop() {
        for (at in listOf(1, 10, 30)) {
            val drag = drag()
            val seen = frames(drag, { if (it == at) drag.nextHour() }) { drag.go(10) }
            assertEquals("forecast at $at", 10.0, seen.last(), 1e-6)
            assertEquals(ORIGIN + 10 * HOUR, state.picked)
            assertEquals(ORIGIN + 10 * HOUR, drag.timeOf(drag.stop))
            assertTrue("no jump", seen.zipWithNext { a, b -> b - a }.all { it in -1e-6..1.0 })
            state.followNow()
        }
    }

    @Test
    fun aNewForecastDuringAThrowDoesNotMoveTheStop() {
        val thrown = drag().let { d -> frames(d) { d.release(-420f) }.last() }
        state.followNow()
        val drag = drag()
        val seen = frames(drag, { if (it == 12) drag.nextHour() }) { drag.release(-420f) }
        assertEquals(thrown, seen.last(), 1e-6)
        assertEquals(ORIGIN + (thrown * HOUR).toLong(), state.picked)
        assertTrue("no jump", seen.zipWithNext { a, b -> b - a }.all { it in -1e-6..1.0 })
    }

    @Test
    fun aNewForecastLeavesTheLandUnderTheHand() {
        val drag = drag()
        frames(drag) {
            drag.drag(androidx.compose.foundation.MutatePriority.UserInput) {
                dragBy(-28 * 5.3f)
                drag.nextHour()
                assertEquals(5.3, drag.hours(), 1e-3)
                dragBy(-28f)
                assertEquals("and it goes on from there", 6.3, drag.hours(), 1e-3)
            }
            drag.release(0f)
        }
        assertEquals(6.0, drag.hours(), 1e-6)
        assertEquals(ORIGIN + 6 * HOUR, state.picked)
    }

    @Test
    fun aGlideToNowEndsAtTheHourThatRunsThen() {
        val drag = drag()
        frames(drag) { drag.go(6) }
        val seen = frames(drag, { if (it == 10) drag.nextHour() }) { drag.go(0) }
        assertEquals(1.0, seen.last(), 1e-6)
        assertNull(state.picked)
        assertTrue("no jump", seen.zipWithNext { a, b -> abs(b - a) }.all { it < 1 })
    }

    @Test
    fun anUnmeasuredHourThatIsOverIsNoPlaceToRest() {
        val drag = drag(land(past = 5))
        frames(drag) { drag.dispatchRawDelta(28 * 5f); drag.release(0f) }
        assertEquals("a reading is", -5.0, drag.hours(), 1e-6)
        frames(drag) { drag.dispatchRawDelta(-28 * 2f); drag.release(0f) }
        assertEquals("back to now", 0.0, drag.hours(), 1e-6)
    }

    @Test
    fun aScreenReaderAlwaysMovesAtLeastOneStop() {
        assertEquals(0, stepsTo(5f, 5))
        assertEquals(1, stepsTo(5.3f, 5))
        assertEquals(-1, stepsTo(4.9f, 5))
        assertEquals(3, stepsTo(8.2f, 5))
        assertEquals(-4, stepsTo(1f, 5))
    }
}
