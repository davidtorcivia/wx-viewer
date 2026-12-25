package zone.disinfo.wx.ui.city

import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.StripAxis

/** The hours that are named under the strip. */
class StripHoursTest {
    private fun hours(start: ZonedDateTime) = List(48) { i ->
        val at = start.plusHours(i.toLong())
        PageHour(i, 0, "", at.hour, if (i > 0 && at.minusHours(1).toLocalDate() != at.toLocalDate()) at.dayOfWeek.name else null, null, emptyList(), null, null, "", emptyList(), "")
    }

    private fun day(month: Int, day: Int, hour: Int) = ZonedDateTime.of(2026, month, day, hour, 0, 0, 0, BostonDays.ZONE)

    private fun touch(hours: List<PageHour>, named: List<Int>, broad: Float) = named.zipWithNext().any { (a, b) -> StripAxis.x(hours[b].at.toFloat()) - StripAxis.x(hours[a].at.toFloat()) < broad + 5 }

    @Test
    fun theyAreThoseOfTheClockAndNotEveryThirdFromNow() {
        val hours = hours(day(10, 14, 14))
        val named = StripHours.named(hours) { 38f }
        assertEquals(listOf(0, 4, 7, 10, 13), named.take(5))
        assertEquals(listOf(18, 21, 0, 3), named.drop(1).take(4).map { hours[it].clock })
    }

    @Test
    fun largeLettersNameFewerHoursAndNeverTouch() {
        val hours = hours(day(10, 14, 14))
        for ((broad, step) in listOf(38f to 3, 60f to 6, 100f to 12, 200f to 24)) {
            val named = StripHours.named(hours) { broad }
            assertTrue("$broad", named.drop(1).all { hours[it].clock % step == 0 })
            assertTrue("$broad", !touch(hours, named, broad))
        }
    }

    /** One night of 25 hours and one of 23: at the change a name may be missing, and everywhere else they stand as ever. */
    @Test
    fun theChangeOfTheClockCostsOneNameAtTheMost() {
        for ((month, first) in listOf(10 to 30, 3 to 6)) for (hour in 0..47) for (broad in listOf(28f, 34f, 38f)) {
            val hours = hours(day(month, first, 0).plusHours(hour.toLong()))
            val named = StripHours.named(hours) { broad }
            val name = "from $month/$first and $hour hours, $broad wide"
            assertTrue(name, !touch(hours, named, broad))
            val thirds = hours.indices.filter { hours[it].clock % 3 == 0 && StripAxis.x(it.toFloat()) > StripAxis.x(0f) + broad + 7 }
            assertTrue("$name: ${named.size - 1} of ${thirds.size}", named.size - 1 >= thirds.size - 1)
            assertTrue("$name: every midnight", hours.filter { it.clock == 0 && it.at in thirds }.all { it.at in named })
        }
    }
}
