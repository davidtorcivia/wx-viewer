package zone.disinfo.wx.ui.city

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.city.press.StripAxis

/** The hours that are named under the strip. */
class StripHoursTest {
    /** Forty-eight hours, the first at [clock]; [midnight]: at which of them a day begins, if not after 24 hours. */
    private fun hours(clock: Int, midnights: List<Int> = listOf(24 - clock, 48 - clock)) =
        List(48) { PageHour(it, 0, "", if (it in midnights) "Thursday" else null, null, emptyList(), null, null, "", emptyList(), "") }

    @Test
    fun theyAreThoseOfTheClockAndNotEveryThirdFromNow() {
        val hours = hours(14)
        assertEquals(listOf(0, 4, 7, 10, 13), StripHours.named(hours) { 38f }.take(5))
        assertEquals(listOf(18, 21, 0, 3), StripHours.named(hours) { 38f }.drop(1).take(4).map { StripHours.clocks(hours)[it] })
    }

    @Test
    fun largeLettersNameFewerHoursAndNeverTouch() {
        val hours = hours(14)
        for ((broad, step) in listOf(38f to 3, 60f to 6, 100f to 12, 200f to 24)) {
            val named = StripHours.named(hours) { broad }
            assertTrue("$broad", named.drop(1).all { StripHours.clocks(hours)[it] % step == 0 })
            assertTrue("$broad", named.zipWithNext().all { (a, b) -> StripAxis.x(b.toFloat()) - StripAxis.x(a.toFloat()) >= broad + 5 })
        }
    }

    @Test
    fun theChangeOfTheClockMovesTheHoursBehindIt() {
        // From 14:00 on; the night has 25 hours.
        val clocks = StripHours.clocks(hours(14, listOf(10, 35)))
        assertEquals(listOf(14, 23, 0, 23, 0, 1), listOf(0, 9, 10, 33, 35, 36).map { clocks[it] })
    }
}
