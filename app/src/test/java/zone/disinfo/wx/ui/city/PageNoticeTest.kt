package zone.disinfo.wx.ui.city

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.WxState
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.OfficialAlert

/** What the page says of the forecast itself, and of warnings that nobody could ask for. */
class PageNoticeTest {
    private val doors = PageDoors(listOf(BostonDays.PLACE), BostonDays.PLACE, {}, {}, {}, {}, onRefresh = {}, onLocate = {})
    private val fresh = WxState(AppSettings(), BostonDays.PLACE.id, forecast = BostonDays.FORECAST.copy(fetchedAt = BostonDays.NOW))
    private val evening = fresh.copy(forecast = BostonDays.FORECAST.copy(fetchedAt = BostonDays.NOW - 8 * HOUR), cached = true)

    private fun says(state: WxState) = notice(state, BostonDays.NOW, doors)?.run { says to act?.first }

    @Test
    fun anOldForecastTellsItsAgeAlsoWhileANewOneIsOnItsWay() {
        assertEquals("Saved 8 h ago" to "Try again", says(evening.copy(error = "Offline")))
        assertEquals("the request runs", "Saved 8 h ago, updating" to null, says(evening.copy(loading = true)))
        assertEquals("somebody has asked for it", "Saved 8 h ago, updating" to null, says(evening.copy(loading = true, refreshing = true)))
        assertNull("the new one is there, its days still come", says(fresh.copy(loading = true)))
        assertNull("twenty minutes are no age", says(fresh.copy(forecast = BostonDays.FORECAST.copy(fetchedAt = BostonDays.NOW - HOUR / 3), cached = true, loading = true)))
        assertEquals("Refreshing" to null, says(fresh.copy(loading = true, refreshing = true)))
        assertEquals("Nobody answers" to "Try again", says(fresh.copy(forecast = null, error = "Nobody answers")))
        assertNull(says(fresh.copy(forecast = null, loading = true)))
    }

    @Test
    fun whenNobodyCouldAskForWarningsThePageSaysSo() {
        val unknown = fresh.copy(warningsUnavailable = true)
        assertEquals("Official warnings unavailable" to "Try again", unwarned(unknown, doors)?.run { says to act?.first })
        assertNull(unwarned(fresh, doors))
        assertNull("one that is known is in force", unwarned(unknown.copy(warnings = listOf(WARNING)), doors))
        assertNull("without a forecast nothing looks like an all-clear", unwarned(unknown.copy(forecast = null), doors))
    }

    /** Two lines at the most, and what somebody must know is never left out for the other. */
    @Test
    fun aWarningAndTheAgeOfTheForecastStandBoth() {
        val warning = PageWarning("Wind advisory until 10 PM", 1)
        fun lines(state: WxState, warning: PageWarning? = null) = PageLines(warning, doors.copy(notice = notice(state, BostonDays.NOW, doors), unwarned = unwarned(state, doors)))
        for (state in listOf(evening, evening.copy(loading = true))) for (w in listOf(warning, null)) {
            val lines = lines(state.copy(warningsUnavailable = true), w)
            assertTrue(lines.isBoth)
            assertEquals("not beside a warning that is there", w == null, lines.unwarned != null)
            assertTrue(lines.second!!.says.startsWith("Saved 8 h ago"))
        }
        assertFalse("what passes by itself needs no line beside a warning", lines(fresh.copy(loading = true, refreshing = true), warning).isBoth)
        lines(fresh).let { assertFalse(it.isFirst || it.second != null) }
    }

    private companion object {
        const val HOUR = 3_600_000L
        val WARNING = OfficialAlert("w", "Wind Advisory", "Wind.", "Moderate", BostonDays.NOW + 8 * HOUR)
    }
}
