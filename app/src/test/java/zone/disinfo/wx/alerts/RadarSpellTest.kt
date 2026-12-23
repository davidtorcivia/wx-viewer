package zone.disinfo.wx.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AlertType
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.RainEvent
import zone.disinfo.wx.data.RainNotification
import zone.disinfo.wx.data.RainNowcast

/** Live-rain alerts over an afternoon of showers, one check at a time. */
class RadarSpellTest {
    private val noon = 1_790_784_000_000L
    private val minute = 60_000L
    private val place = Place("home", "Home", 40.75, -73.99)
    private val settings =
        AlertSettings(
            enabled = true,
            enabledPlaceIds = setOf(place.id),
            types = setOf(AlertType.RADAR_RAIN),
        )

    /** What the server answers at [now] when it rains during [showers], in minutes after noon. */
    private fun answer(now: Long, showers: List<IntRange>): Pair<RainNowcast, RainNotification> {
        val scan = now - now % (2 * minute)
        fun wet(at: Long) = showers.any { (at - noon) / minute in it }
        val rates = List(121) { if (wet(scan + it * minute)) 3.0 else 0.0 }
        val first = rates.indexOfFirst { it > 0 }
        val last = (first until 121).firstOrNull { first >= 0 && rates[it] == 0.0 }
        val start = if (first > 0) scan + first * minute else null
        val end = if (first >= 0) last?.let { scan + it * minute } else null
        val peak = if (first >= 0) "moderate" else null
        val rate = if (first >= 0) 3.0 else null
        val kind = if (first >= 0) PrecipKind.RAIN else null
        val event = peak?.let { RainEvent(start, end, it, kind, rate) }
        return RainNowcast(
            scan,
            60,
            List(121) { 0.0 },
            List(121) { false },
            event,
            now,
            rateMmH = rates,
            kinds = List(121) { PrecipKind.RAIN },
            hasTypedRates = true,
        ) to
            RainNotification(
                notify = start != null && start - now in 1..60 * minute,
                raining = first == 0,
                text = if (event == null) "" else "Rain starting in 10 min",
                startMillis = start,
                endMillis = end,
                peak = peak,
                snow = false,
                scanMillis = scan,
                fetchedAt = now,
                kind = kind,
                rateMmH = rate,
                hasTypedRates = true,
            )
    }

    private inner class Phone(val settings: AlertSettings) {
        val sent = mutableListOf<Int>()
        var records = emptyList<AlertRecord>()

        fun check(at: Int, showers: List<IntRange>, where: Place = place) {
            val now = noon + at * minute
            val (nowcast, decision) = answer(now, showers)
            records = RadarRainAlerts.reconcileSpell("s", where, decision, records, now)
            for (candidate in
                RadarRainAlerts.candidates(where, nowcast, decision, settings, now)) {
                if (!AlertDedupe.shouldSend("s", candidate, records, now)) continue
                records = listOf(AlertDedupe.record("s", candidate, now)) + records
                sent += at
            }
        }
    }

    @Test
    fun aSecondShowerWithinTheHourGetsItsOwnAlert() {
        val phone = Phone(settings)
        // 2:00 to 2:20, then 3:10 to 3:40.
        for (at in 0..240 step 15) phone.check(at, listOf(120 until 140, 190 until 220))
        assertEquals(listOf(90, 165), phone.sent)
    }

    @Test
    fun aShortLullIsStillTheSameRain() {
        val phone = Phone(settings)
        for (at in 0..240 step 2) phone.check(at, listOf(60 until 80, 90 until 110))
        assertEquals(1, phone.sent.size)
    }

    @Test
    fun rainThatKeepsSlippingLaterIsNotAnnouncedAgain() {
        val phone = Phone(settings)
        // Always "in ten minutes", for an hour and a half.
        for (at in 0..90 step 2) phone.check(at, listOf(at + 10 until at + 20))
        assertEquals(listOf(0), phone.sent)
    }

    @Test
    fun aLatchLeftFromLastNightDoesNotBlockTheMorning() {
        val phone = Phone(settings)
        phone.check(0, listOf(10 until 60))
        // No checks at all for nine hours, then rain is close again.
        phone.check(540, listOf(560 until 600))
        assertEquals(listOf(0, 540), phone.sent)
    }

    @Test
    fun aShortWindowIsWidenedForPeriodicChecksOnly() {
        val five = settings.copy(radarLeadMinutes = 5)
        val long = settings.copy(radarLeadMinutes = 45)
        assertEquals(25, RadarRainAlerts.scheduledWindow(five).radarLeadMinutes)
        assertEquals(45, RadarRainAlerts.scheduledWindow(long).radarLeadMinutes)
        // Whatever the minute rain starts, a check every 15 minutes gets there first.
        for (onset in 60 until 75) {
            val showers = listOf(onset until onset + 30)
            val periodic = Phone(RadarRainAlerts.scheduledWindow(five))
            for (at in 0..90 step 15) periodic.check(at, showers)
            assertEquals("rain at minute $onset", 1, periodic.sent.size)
            val watch = Phone(five)
            for (at in 0..90 step 2) watch.check(at, showers)
            assertTrue("rain at minute $onset", watch.sent.single() >= onset - 5)
        }
    }

    @Test
    fun theLatchTravelsWithTheCurrentLocationButNotAcrossTown() {
        val here = place.copy(id = "here", lat = 40.7499, isCurrent = true)
        val showers = listOf(30 until 90)
        val phone = Phone(settings)
        phone.check(4, showers, here)
        phone.check(6, showers, here.copy(lat = 40.7501))
        assertEquals(listOf(4), phone.sent)
        phone.check(8, showers, here.copy(lat = 40.95))
        assertEquals(listOf(4, 8), phone.sent)
        // Back at the first spot, that alert still counts.
        phone.check(10, showers, here)
        assertEquals(listOf(4, 8), phone.sent)
    }

    @Test
    fun dryNowIsDryEvenWithRainOnTheWay() {
        val now = noon
        assertTrue(answer(now, listOf(40 until 60)).second.isCurrentlyDry(now))
        assertFalse(answer(now, listOf(0 until 60)).second.isCurrentlyDry(now))
        assertFalse(answer(now, listOf(40 until 60)).second.isClear(now))
    }
}
