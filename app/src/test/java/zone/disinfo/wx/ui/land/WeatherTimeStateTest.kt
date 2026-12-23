package zone.disinfo.wx.ui.land

import androidx.compose.runtime.saveable.SaverScope
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.*

class WeatherTimeStateTest {
    private val hour = 3_600_000L
    private val now = Instant.parse("2026-06-10T18:20:00Z").toEpochMilli()
    private val origin = now - 20 * 60_000

    private fun hours(range: IntRange) = range.map { WeatherHour(origin + it * hour, tempF = 60.0 + it) }

    private val forecast =
        Forecast(
            hours = hours(-4..80),
            days = (10..19).map { WeatherDay("2026-06-$it", highF = 80.0) },
            timeZone = "America/New_York",
        )
    private val station = WeatherHistory("KNYC", "Central Park", 3.0, hours(-24..-1))
    private val land = landForecast(forecast, station, now)
    private val blind = landForecast(forecast, null, now)

    private fun picked(hours: Int) = WeatherTimeState().apply { pick(origin + hours * hour) }

    /** What Android keeps while the process is gone, and what is made of it afterwards. */
    private fun WeatherTimeState.throughProcessDeath(): WeatherTimeState {
        val kept = with(WeatherTimeState.Saver) { SaverScope { true }.save(this@throughProcessDeath) }
        return kept?.let(WeatherTimeState.Saver::restore) ?: WeatherTimeState()
    }

    @Test
    fun itFollowsTheClockUntilAMomentIsPicked() {
        val state = WeatherTimeState()
        assertNull(state.moment(land, now))
        assertEquals(now, state.time(land, now))
        assertEquals(now + 5 * hour, state.time(land, now + 5 * hour))
        assertTrue(state.atNow(land, now))
        state.pick(origin + 6 * hour)
        assertEquals(origin + 6 * hour, state.moment(land, now))
        assertEquals(origin + 6 * hour, state.time(land, now))
        assertFalse(state.atNow(land, now))
        state.followNow()
        assertNull(state.moment(land, now))
    }

    @Test
    fun thePickedMomentSurvivesProcessDeathAndNowStaysNow() {
        assertEquals(origin + 6 * hour, picked(6).throughProcessDeath().moment(land, now))
        assertNull(WeatherTimeState().throughProcessDeath().picked)
        // The clock went on meanwhile: the moment did not.
        val later = now + 2 * hour
        assertEquals(
            origin + 6 * hour,
            picked(6).throughProcessDeath().moment(landForecast(forecast, null, later), later),
        )
    }

    @Test
    fun anAnswerStillBeingBuiltDoesNotLoseTheMoment() {
        val state = picked(30)
        val answers =
            listOf(
                null,
                forecast.copy(hours = emptyList(), building = true),
                forecast.copy(hours = emptyList(), days = emptyList(), building = true, dailyBuilding = true),
                forecast.copy(days = emptyList(), dailyBuilding = true),
            )
        for (answer in answers) {
            val partial = landForecast(answer, station, now)
            state.forgetIfOver(partial, now, readingsPending = false)
            assertEquals(origin + 30 * hour, state.moment(partial, now))
        }
        assertEquals(origin + 30 * hour, state.moment(land, now))
    }

    @Test
    fun beyondTheLastKnownMomentItStandsAtThatMomentAndComesBackWithTheData() {
        val state = picked(30)
        val short = landForecast(Forecast(hours = hours(0..11), timeZone = "UTC"), null, now)
        assertEquals(origin + 11 * hour, state.moment(short, now))
        state.forgetIfOver(short, now, readingsPending = false)
        assertEquals(origin + 30 * hour, state.moment(land, now))
    }

    @Test
    fun aMomentThatIsOverNeedsAReading() {
        assertEquals(origin - 5 * hour, picked(-5).moment(land, now))
        assertNull(picked(-5).moment(blind, now))
        // Before the first reading there is nothing to return to.
        assertNull(picked(-40).moment(land, now))
        // The hour that is still running is not over.
        assertEquals(origin, picked(0).moment(blind, now))
    }

    @Test
    fun aPickedHourIsOverAfterAnHourAlsoInAForecastOfEveryThirdOne() {
        val sparse =
            Forecast(
                hours = (0..20).map { WeatherHour(origin + it * 3 * hour, tempF = 60.0 + it) },
                timeZone = "America/New_York",
                hourlyStepMillis = 3 * hour,
            )
        val state = picked(3)
        val during = origin + 4 * hour - 1
        assertEquals(origin + 3 * hour, state.moment(landForecast(sparse, null, during), during))
        val after = origin + 4 * hour
        val land = landForecast(sparse, null, after)
        assertNull(state.moment(land, after))
        state.forgetIfOver(land, after, readingsPending = false)
        assertNull(state.picked)
    }

    @Test
    fun anHourTheNewForecastNoLongerReachesBackToIsNowUntilItIsThereAgain() {
        val state = picked(0)
        // Readings of the hours before do not stand in for the running one.
        for (first in 1..2) for (history in listOf(null, station)) {
            val later = landForecast(forecast.copy(hours = hours(first..80)), history, now)
            assertNull(state.moment(later, now))
            state.forgetIfOver(later, now, readingsPending = false)
        }
        assertEquals(origin, state.moment(blind, now))
        // A gap further on is a moment of its own: the land goes on under it.
        val holed = hours(0..80).filter { it.timeMillis != origin + 6 * hour }
        val gap = landForecast(forecast.copy(hours = holed), null, now)
        assertEquals(origin + 6 * hour, picked(6).moment(gap, now))
    }

    @Test
    fun anHourThatPassesOnScreenReturnsToNowForGood() {
        val state = picked(1)
        val later = now + 2 * hour
        val stale = landForecast(forecast, null, later)
        assertNull(state.moment(stale, later))
        state.forgetIfOver(stale, later, readingsPending = true)
        assertNull(state.picked)
        // A reading of that hour comes in with the next refresh and must not pull the page back.
        val read = WeatherHistory("KNYC", "Central Park", 3.0, hours(-24..2))
        assertNull(state.moment(landForecast(forecast, read, later), later))
    }

    @Test
    fun aRestoredMomentOfYesterdayWaitsForItsReadings() {
        val state = picked(-5).throughProcessDeath()
        assertNull(state.moment(blind, now))
        state.forgetIfOver(blind, now, readingsPending = true)
        assertEquals(origin - 5 * hour, state.moment(land, now))
        // Once readings are in and have nothing for it, it is gone.
        val empty = landForecast(forecast, station.copy(hours = hours(-2..-1)), now)
        state.forgetIfOver(empty, now, readingsPending = false)
        assertNull(state.moment(land, now))
    }
}
