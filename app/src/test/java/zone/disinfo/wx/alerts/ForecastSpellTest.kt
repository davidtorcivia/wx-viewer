package zone.disinfo.wx.alerts

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AlertType
import zone.disinfo.wx.data.Forecast
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.WeatherHour

/** Hourly-model alerts replayed check by check, the way the background worker runs them. */
class ForecastSpellTest {
    private val start = Instant.parse("2027-01-12T18:00:00Z").toEpochMilli()
    private val place = Place("msp", "Minneapolis, MN", 44.98, -93.27)
    private val hour = AlertRules.HOUR

    private fun settings(type: AlertType) =
        AlertSettings(enabled = true, enabledPlaceIds = setOf(place.id), types = setOf(type))

    /** Forecast for the 84 hours after the check, from weather indexed by hours since [start]. */
    private fun forecast(now: Long, weather: (Int) -> WeatherHour?): Forecast {
        val first = ((now - start) / hour).toInt()
        return Forecast(
            hours =
                (first..first + 84).mapNotNull { i ->
                    weather(i)?.copy(timeMillis = start + i * hour)
                },
            timeZone = "America/Chicago",
            fetchedAt = now,
            sourceRun =
                DateTimeFormatter.ofPattern("yyyyMMddHH")
                    .withZone(ZoneOffset.UTC)
                    .format(Instant.ofEpochMilli(now)),
        )
    }

    private fun hourOf(temp: Double? = null, gust: Double? = null, rain: Double? = null) =
        WeatherHour(0, tempF = temp, gustMph = gust, precipIn = rain, snowy = false)

    private inner class Phone(val type: AlertType) {
        val sent = mutableListOf<Pair<Double, AlertCandidate>>()
        private var records = emptyList<AlertRecord>()

        /** Checks every 15 minutes from hour [from] until hour [to]. */
        fun run(from: Int, to: Int, weather: (Int) -> WeatherHour?) {
            for (tick in from * 4 until to * 4) {
                val now = start + tick * hour / 4
                for (candidate in
                    AlertRules.forecastCandidates(
                        place,
                        forecast(now, weather),
                        settings(type),
                        now,
                    )) {
                    records = AlertDedupe.followSpell("s", candidate, records)
                    if (!AlertDedupe.shouldSend("s", candidate, records, now)) continue
                    records =
                        AlertDedupe.prune(
                            listOf(AlertDedupe.record("s", candidate, now)) + records,
                            now,
                        )
                    sent += tick / 4.0 to candidate
                }
            }
        }
    }

    @Test
    fun aThreeDayColdSpellIsOneAlertWithItsEndAndItsLow() {
        val phone = Phone(AlertType.COLD)
        // 10 PM to 10 PM three days later, coldest on the second night.
        phone.run(0, 90) { i ->
            hourOf(temp = if (i !in 10 until 82) 30.0 else if (i == 40) -8.0 else 12.0)
        }
        val (at, alert) = phone.sent.single()
        assertEquals("announced as soon as it is 12 hours out", 0.0, at, 0.0)
        assertEquals(start + 10 * hour, alert.startsAt)
        assertEquals(start + 82 * hour, alert.expiresAt)
        assertEquals(-8.0, alert.value!!, 0.0)
        assertEquals(start + 40 * hour, alert.peakAt)
        assertFalse(alert.openEnded)
    }

    @Test
    fun aSpellLongerThanTheForecastStaysOneAlertWhileItsEndMovesOut() {
        val phone = Phone(AlertType.COLD)
        phone.run(0, 200) { hourOf(temp = 5.0) }
        val alert = phone.sent.single().second
        assertTrue(alert.openEnded)
        assertEquals(start + 85 * hour, alert.expiresAt)
    }

    @Test
    fun shiftingModelRunsAndShortLullsAreTheSameSpell() {
        val phone = Phone(AlertType.WIND)
        phone.run(0, 3) { i -> hourOf(gust = if (i in 6..12) 45.0 else 10.0) }
        phone.run(3, 6) { i -> hourOf(gust = if (i in 9..15 && i != 11) 48.0 else 10.0) }
        phone.run(6, 20) { i -> hourOf(gust = if (i in 8..17) 41.0 else 10.0) }
        assertEquals(1, phone.sent.size)
    }

    @Test
    fun aSecondSpellAfterAClearGapIsAnnouncedAgain() {
        val phone = Phone(AlertType.COLD)
        phone.run(0, 60) { i -> hourOf(temp = if (i in 8..15 || i in 32..39) 15.0 else 28.0) }
        assertEquals(
            listOf(start + 8 * hour, start + 32 * hour),
            phone.sent.map { it.second.startsAt },
        )
    }

    @Test
    fun onlyAMuchWorseForecastInterruptsAgain() {
        val cold = Phone(AlertType.COLD)
        cold.run(0, 4) { hourOf(temp = 15.0) }
        cold.run(4, 8) { hourOf(temp = 8.0) }
        assertEquals(1, cold.sent.size)
        cold.run(8, 12) { hourOf(temp = 4.0) }
        assertEquals(listOf(15.0, 4.0), cold.sent.map { it.second.value })
        // Back and forth between the two runs says nothing new.
        cold.run(12, 16) { hourOf(temp = 15.0) }
        cold.run(16, 20) { hourOf(temp = 4.0) }
        assertEquals(2, cold.sent.size)

        val wind = Phone(AlertType.WIND)
        wind.run(0, 2) { i -> hourOf(gust = if (i in 5..9) 40.0 else 0.0) }
        wind.run(2, 4) { i -> hourOf(gust = if (i in 5..9) 54.0 else 0.0) }
        assertEquals(1, wind.sent.size)
        wind.run(4, 6) { i -> hourOf(gust = if (i in 5..9) 60.0 else 0.0) }
        assertEquals(2, wind.sent.size)

        val rain = Phone(AlertType.RAIN)
        rain.run(0, 2) { i -> hourOf(rain = if (i in 5..9) 0.02 else 0.0) }
        rain.run(2, 4) { i -> hourOf(rain = if (i in 5..9) 0.2 else 0.0) }
        assertEquals(1, rain.sent.size)
        rain.run(4, 5) { i -> hourOf(rain = if (i in 5..9) 1.2 else 0.0) }
        assertEquals(2, rain.sent.size)
    }

    @Test
    fun aLateAlertForOngoingWindLastsUntilTheWindDoes() {
        val now = start + hour - 5 * 60_000
        val alert =
            AlertRules.forecastCandidates(
                    place,
                    forecast(now) { i -> hourOf(gust = if (i <= 3) 45.0 else 5.0) },
                    settings(AlertType.WIND),
                    now,
                )
                .single()
        assertEquals(start + 4 * hour, alert.expiresAt)
    }

    @Test
    fun theLookaheadLimitsWhenASpellIsAnnouncedNotHowLongItIsSaidToLast() {
        val weather = { i: Int -> hourOf(temp = if (i in 13..50) 0.0 else 40.0) }
        fun at(hours: Int) =
            AlertRules.forecastCandidates(
                place,
                forecast(start + hours * hour, weather),
                settings(AlertType.COLD),
                start + hours * hour,
            )
        assertTrue(at(0).isEmpty())
        assertEquals(start + 51 * hour, at(1).single().expiresAt)
    }
}
