package zone.disinfo.wx.alerts

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AlertType
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.data.TemperatureUnit
import zone.disinfo.wx.data.UnitPreferences
import zone.disinfo.wx.data.WindUnit

class AlertTextTest {
    private val central = ZoneId.of("America/Chicago")
    private val eastern = ZoneId.of("America/New_York")
    private val place = Place("msp", "Minneapolis, MN", 44.98, -93.27)
    private val us = UnitPreferences()
    private val metric =
        UnitPreferences(TemperatureUnit.C, WindUnit.KMH, PrecipitationUnit.MM, ClockFormat.H24)
    private val now = at("2027-01-11T12:20:00")

    private fun at(local: String) =
        java.time.LocalDateTime.parse(local).atZone(central).toInstant().toEpochMilli()

    private fun text(
        candidate: AlertCandidate,
        units: UnitPreferences = us,
        now: Long = this.now,
        device: ZoneId = central,
    ) =
        AlertText.title(candidate, units) +
            "\n" +
            AlertText.body(candidate, AlertSettings(), units, now, device)

    private val cold =
        AlertCandidate(
            place,
            AlertType.COLD,
            "COLD",
            at("2027-01-11T23:00:00"),
            at("2027-01-14T09:00:00"),
            -8.4,
            "America/Chicago",
            peakAt = at("2027-01-13T06:00:00"),
        )

    @Test
    fun aForecastSaysWhatWhereAndWhen() {
        assertEquals(
            "Cold to -8°F · Minneapolis, MN\n" +
                "20°F or colder from Mon 11 PM to Thu 9 AM, coldest around Wed 6 AM. From the hourly forecast model; timing can shift.",
            text(cold),
        )
        assertEquals(
            "Cold to -22°C · Minneapolis, MN\n" +
                "-7°C or colder from Mon 23:00 to Thu 09:00 CST, coldest around Wed 06:00. From the hourly forecast model; timing can shift.",
            text(cold, metric, device = eastern),
        )
        assertEquals(
            "Cold to -8°F · Minneapolis, MN\n" +
                "20°F or colder until at least Thu 9 AM, coldest around 6 AM. From the hourly forecast model; timing can shift.",
            text(cold.copy(openEnded = true), now = at("2027-01-13T01:00:00")),
        )
    }

    @Test
    fun rainGivesItsHeaviestHourInTheChosenUnits() {
        val rain =
            cold.copy(
                type = AlertType.RAIN,
                startsAt = at("2027-01-11T14:00:00"),
                expiresAt = at("2027-01-11T18:00:00"),
                peakAt = at("2027-01-11T16:00:00"),
                value = 0.3,
            )
        assertEquals(
            "Rain forecast · Minneapolis, MN\n" +
                "Expected from Mon 2 PM to 6 PM, heaviest around 4 PM. Up to 0.30\" in an hour. From the hourly forecast model; timing can shift.",
            text(rain),
        )
        assertEquals(
            "Rain forecast · Minneapolis, MN\n" +
                "Expected until 18:00, heaviest this hour. Up to 8 mm in an hour. From the hourly forecast model; timing can shift.",
            text(rain, metric, now = at("2027-01-11T16:30:00")),
        )
        assertEquals(
            "Wind to 72 km/h · Minneapolis, MN\n" +
                "56 km/h or more from Mon 14:00 to 15:00. From the hourly forecast model; timing can shift.",
            text(
                rain.copy(
                    type = AlertType.WIND,
                    value = 45.0,
                    peakAt = rain.startsAt,
                    expiresAt = at("2027-01-11T15:00:00"),
                ),
                metric,
            ),
        )
    }

    @Test
    fun aWarningLeadsWithItsNameAndHowLongItLasts() {
        val warning =
            AlertCandidate(
                place,
                AlertType.OFFICIAL,
                "w",
                now,
                at("2027-01-11T12:45:00"),
                warningTitle =
                    "Tornado Warning issued January 11 at 12:19PM CST until January 11 at 12:45PM CST by NWS Twin Cities MN",
                warningDescription = "Take shelter now.",
            )
        assertEquals(
            "Tornado Warning · Minneapolis, MN\nUntil 12:45 PM CST. Take shelter now.",
            text(warning),
        )
        assertEquals(
            "River Flood Warning · Minneapolis, MN\nFrom Tue 6 AM to Jan 25, 6 AM CST. Open the app for details.",
            text(
                warning.copy(
                    startsAt = at("2027-01-12T06:00:00"),
                    expiresAt = at("2027-01-25T06:00:00"),
                    warningTitle = "River Flood Warning",
                    warningDescription = "",
                )
            ),
        )
    }

    @Test
    fun liveRainNamesTheClockTimeBecauseMinutesGoStale() {
        val rain =
            AlertCandidate(
                place,
                AlertType.RADAR_FREEZING_RAIN,
                "r",
                at("2027-01-11T12:32:00"),
                at("2027-01-11T13:12:00"),
                radarText = "Light freezing rain starting in 14 min, for about 40 min",
                radarKind = PrecipKind.FREEZING_RAIN,
                radarOnsetKind = PrecipKind.FREEZING_RAIN,
                radarHasTypedRates = true,
            )
        assertEquals(
            "Freezing rain soon · Minneapolis, MN\n" +
                "Light freezing rain starting in 12 min (about 12:32 PM), for about 40 min. From live radar; timing and intensity can change.",
            text(rain),
        )
        assertEquals(
            "Freezing rain possible · Minneapolis, MN\n" +
                "Precipitation starting in 12 min (about 13:32); freezing rain is possible during this spell. From live radar; timing and intensity can change.",
            text(rain.copy(radarOnsetKind = PrecipKind.RAIN), metric, device = eastern),
        )
    }
}
