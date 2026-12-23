package zone.disinfo.wx.ui.land

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LandAxisTest {
    private val hour = 3_600_000L
    private val ny = ZoneId.of("America/New_York")

    private fun at(value: String) = Instant.parse(value).toEpochMilli()

    private fun local(time: Long, zone: ZoneId): LocalTime =
        Instant.ofEpochMilli(time).atZone(zone).toLocalTime()

    private fun midnight(date: String, zone: ZoneId) =
        LocalDate.parse(date).atStartOfDay(zone).toInstant().toEpochMilli()

    /** 2 PM in New York on an ordinary Wednesday: the page the client swiped. */
    private val now = at("2026-06-10T18:00:00Z")
    private val axis = LandAxis(now, now - 14 * hour, now + 226 * hour, ny, now + 80 * hour)

    private fun x(hours: Int) = axis.x(now + hours * hour)

    /** Printed by design/scroll/timemap.py, `u_of` and `R`, for the page the client approved. */
    @Test
    fun landAndRulerKeepTheScaleTheClientSwiped() {
        val land =
            mapOf(
                0 to 384.0, 1 to 412.0, 6 to 552.0, 24 to 1056.0, 46 to 1672.0, 48 to 1728.0,
                54 to 1879.2, 60 to 2002.4, 72 to 2189.7, 96 to 2434.0, 120 to 2605.3,
                144 to 2752.1, 168 to 2890.7, 192 to 3026.5, 226 to 3217.4,
            )
        land.forEach { (hours, u) -> assertEquals("land at $hours h", u, x(hours), .06) }
        val ruler =
            mapOf(
                -14 to .0, -7 to .0165, 0 to .0397, 4 to .0803, 10 to .1627, 22 to .2695,
                34 to .3532, 58 to .4722, 82 to .5476, 130 to .6984, 202 to .9246, 226 to 1.0,
            )
        ruler.forEach { (hours, share) ->
            assertEquals("ruler at $hours h", share, axis.rulerX(now + hours * hour), 1.1e-4)
        }
    }

    @Test
    fun hoursKeepAnEvenPaceForTwoDaysAndThenEachDayIsNarrower() {
        for (h in -30 until 48) assertEquals(28.0, x(h + 1) - x(h), 1e-9)
        val days = (2..12).map { x(it * 24 + 24) - x(it * 24) }
        days.zipWithNext { wide, narrow -> assertTrue("$wide > $narrow", wide > narrow) }
        // The pace itself has no step at the join, or a swipe would feel it.
        val minute = 60_000L
        val join = now + 48 * hour
        val before = axis.x(join) - axis.x(join - minute)
        val after = axis.x(join + minute) - axis.x(join)
        assertEquals(before, after, before * .001)
    }

    @Test
    fun timeOnlyEverRunsToTheRight() {
        val step = 7 * 60_000L
        val times = generateSequence(now - 40 * hour) { it + step }.takeWhile { it < now + 400 * hour }
        times.map(axis::x).zipWithNext().forEach { (a, b) -> assertTrue(b > a) }
        val known = times.filter { it in axis.start..axis.end }
        known.map(axis::rulerX).zipWithNext().forEach { (a, b) -> assertTrue(b > a) }
    }

    @Test
    fun aPlaceOnTheLandOrTheRulerGivesItsMomentBackWithinASecond() {
        var time = now - 40 * hour
        while (time < now + 400 * hour) {
            assertTrue(abs(axis.time(axis.x(time)) - time) <= 1000)
            if (time in axis.start..axis.end)
                assertTrue(abs(axis.timeAtRuler(axis.rulerX(time)) - time) <= 1000)
            time += 11 * 60_000L + 137
        }
    }

    @Test
    fun theRulerStopsAtItsEnds() {
        assertEquals(0.0, axis.rulerX(axis.start - 50 * hour), 0.0)
        assertEquals(1.0, axis.rulerX(axis.end + 50 * hour), 0.0)
        assertTrue(abs(axis.timeAtRuler(-3.0) - axis.start) <= 1)
        assertTrue(abs(axis.timeAtRuler(9.0) - axis.end) <= 1)
    }

    @Test
    fun itSettlesOnTheHourForTwoDaysAndOnDaysAfterThat() {
        val minute = 60_000L
        assertEquals(now, axis.settle(now + 29 * minute))
        assertEquals(now + hour, axis.settle(now + 30 * minute))
        assertEquals(now + 31 * hour, axis.settle(now + 31 * hour + 12 * minute))
        assertEquals(now - 5 * hour, axis.settle(now - 5 * hour - 20 * minute))
        assertEquals(now + 48 * hour, axis.settle(now + 48 * hour + 10 * minute))
        // Friday 2 PM is the last hour; from there on whole days, each at its own noon.
        val far = axis.stops.filter { it > now + 48 * hour }
        assertEquals(
            (13..19).map { LocalDate.of(2026, 6, it) },
            far.map { Instant.ofEpochMilli(it).atZone(ny).toLocalDate() },
        )
        far.forEach { assertEquals(LocalTime.NOON, local(it, ny)) }
        // 3 AM and 9 PM of a far day both belong to it.
        assertEquals(at("2026-06-15T16:00:00Z"), axis.settle(at("2026-06-15T07:00:00Z")))
        assertEquals(at("2026-06-15T16:00:00Z"), axis.settle(at("2026-06-16T01:00:00Z")))
        assertEquals(axis.stops.first(), axis.settle(now - 900 * hour))
        assertEquals(axis.stops.last(), axis.settle(now + 900 * hour))
    }

    @Test
    fun whereHoursEndEarlyTheDaysBeginThere() {
        val short = LandAxis(now, now, now + 226 * hour, ny, now + 5 * hour)
        assertEquals((0L..4L).map { now + it * hour }, short.stops.take(5))
        // It is past noon today, so the next stop is tomorrow.
        assertEquals(at("2026-06-11T16:00:00Z"), short.stops[5])
        val none = LandAxis(now, now, now + 226 * hour, ny, now)
        assertEquals(listOf(now, at("2026-06-11T16:00:00Z")), none.stops.take(2))
    }

    @Test
    fun aThreeHourlyForecastStopsOnlyWhereItSpeaks() {
        val sparse = LandAxis(now, now - 2 * hour, now + 60 * hour, ny, step = 3 * hour)
        assertEquals(listOf(-2L, -1, 0, 3, 6, 9), sparse.stops.take(6).map { (it - now) / hour })
        assertEquals(now + 3 * hour, sparse.settle(now + 2 * hour))
    }

    @Test
    fun theDayTheClocksGoForwardIsAnHourNarrower() = clockChange("2026-03-07T17:00:00Z", "2026-03-08", 23)

    @Test
    fun theDayTheClocksGoBackIsAnHourWider() = clockChange("2026-10-31T16:00:00Z", "2026-11-01", 25)

    private fun clockChange(noonBefore: String, date: String, hours: Int) {
        val day = LocalDate.parse(date)
        val from = midnight(date, ny)
        val to = midnight(day.plusDays(1).toString(), ny)
        // The change is tomorrow, among the hours.
        val origin = at(noonBefore)
        val near = LandAxis(origin, origin, origin + 240 * hour, ny)
        assertEquals(hours * 28.0, near.x(to) - near.x(from), 1e-9)
        // Every elapsed hour is a stop once: none doubled in autumn, none skipped in spring.
        assertEquals(hours, near.stops.count { it >= from && it < to })
        near.stops.take(49).zipWithNext { a, b -> assertEquals(hour, b - a) }
        // The change is five days off, among the days: they still rest at noon by the clock.
        val early = origin - 4 * 24 * hour
        val far = LandAxis(early, early, early + 240 * hour, ny, early + 60 * hour)
        assertEquals(1, far.stops.count { it >= from && it < to })
        far.stops.filter { it > early + 48 * hour }.forEach { assertEquals(LocalTime.NOON, local(it, ny)) }
    }

    @Test
    fun inZonesOfHalfHoursItStopsWhereTheForecastHasAValue() {
        for ((name, minute) in listOf("Asia/Kolkata" to 30, "Asia/Kathmandu" to 45, "America/St_Johns" to 30)) {
            val zone = ZoneId.of(name)
            val there = LandAxis(now, now - 3 * hour, now + 226 * hour, zone, now + 80 * hour)
            there.stops.filter { it <= now + 48 * hour }.forEach {
                assertEquals(0L, it % hour)
                assertEquals(minute, local(it, zone).minute)
            }
            there.stops.filter { it > now + 48 * hour }.forEach {
                assertEquals(LocalTime.NOON, local(it, zone))
            }
            there.stops.zipWithNext { a, b -> assertTrue(b > a) }
        }
    }

    @Test
    fun withNothingKnownItStillHasOnePlaceToStand() {
        for (empty in listOf(LandAxis(now, now, now, ny), LandAxis(now, now + hour, now - hour, ny))) {
            assertEquals(listOf(now), empty.stops)
            assertEquals(now, empty.settle(now + 99 * hour))
            assertTrue(empty.rulerX(now) in 0.0..1.0)
            assertTrue(abs(empty.timeAtRuler(.5) - now) <= 1)
        }
    }
}
