package zone.disinfo.wx.alerts

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AlertType
import zone.disinfo.wx.data.OfficialAlert
import zone.disinfo.wx.data.Place

class AlertRulesTest {
    private val eastern = ZoneId.of("America/New_York")
    private val twoAm = Instant.parse("2027-04-10T06:00:00Z").toEpochMilli()
    private val home = Place("home", "Home", 40.75, -73.99)
    private val here = home.copy(id = "here", name = "Current location", isCurrent = true)
    private val quiet =
        AlertSettings(enabled = true, enabledPlaceIds = setOf(home.id), quietHoursEnabled = true)

    private fun warning(id: String = "w", severity: String = "Severe", place: Place = home) =
        AlertRules.warningCandidates(
                place,
                listOf(OfficialAlert(id, "Warning", "", severity, twoAm + 3_600_000)),
                quiet,
                twoAm,
            )
            .single()

    @Test
    fun severeAndExtremeWarningsComeThroughQuietHours() {
        fun silenced(severity: String) =
            AlertRules.silenced(warning(severity = severity), quiet, twoAm, eastern)
        for (severity in listOf("Extreme", "Severe", "severe", "EXTREME"))
            assertFalse(severity, silenced(severity))
        for (severity in listOf("Moderate", "Minor", "Unknown", ""))
            assertTrue(severity, silenced(severity))
    }

    @Test
    fun everythingElseWaitsUntilQuietHoursEnd() {
        for (type in AlertType.entries - AlertType.OFFICIAL) {
            val alert = AlertCandidate(home, type, "e", twoAm, twoAm + 3_600_000)
            val sevenAm = twoAm + 5 * 3_600_000
            assertTrue(type.name, AlertRules.silenced(alert, quiet, twoAm, eastern))
            assertFalse(type.name, AlertRules.silenced(alert, quiet, sevenAm, eastern))
            assertFalse(
                type.name,
                AlertRules.silenced(alert, quiet.copy(quietHoursEnabled = false), twoAm, eastern),
            )
        }
    }

    @Test
    fun aWarningIsSentOncePerPlaceHoweverFarTheCurrentLocationMoves() {
        var records = listOf(AlertDedupe.record("s", warning(place = here), twoAm))
        fun again(candidate: AlertCandidate) = AlertDedupe.shouldSend("s", candidate, records, twoAm)
        assertFalse(again(warning(place = here.copy(lat = 40.7501))))
        assertFalse(again(warning(place = here.copy(lat = 41.5))))
        assertTrue(again(warning(id = "another", place = here)))
        // A saved place under the same warning is its own opt-in.
        assertTrue(again(warning()))
        records = records + AlertDedupe.record("s", warning(), twoAm)
        assertFalse(again(warning()))
    }

    @Test
    fun forecastAlertsStartOverOnlyAfterARealMove() {
        fun cold(place: Place) =
            AlertCandidate(place, AlertType.COLD, "COLD:1", twoAm, twoAm + 86_400_000, 10.0)
        val records = listOf(AlertDedupe.record("s", cold(here.copy(lat = 40.7499)), twoAm))
        fun again(place: Place) = AlertDedupe.shouldSend("s", cold(place), records, twoAm)
        assertFalse(again(here.copy(lat = 40.7501)))
        assertFalse(again(here.copy(lat = 40.84))) // 10 km
        assertTrue(again(here.copy(lat = 40.90))) // 17 km
    }

    @Test
    fun hereCountsAsASavedPlaceWithinWalkingDistance() {
        val far = home.copy(id = "far", lat = 41.5)
        assertEquals(home, AlertRules.savedTwin(listOf(far, home, here.copy(lat = 40.77))))
        assertNull(AlertRules.savedTwin(listOf(far, home, here.copy(lat = 40.85))))
        assertNull(AlertRules.savedTwin(listOf(far, home)))
    }
}
