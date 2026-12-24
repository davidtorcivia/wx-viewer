package zone.disinfo.wx.map.words

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.RainEvent
import zone.disinfo.wx.data.RainIntensity
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.rainIntensity

class HeadlineTest {
    private val clock = PlaceClock(ATLANTA)

    /** Strength at the place by minutes after 8:00; the last scan is of 8:20. */
    private fun rain(
        scan: String = "8:20",
        kind: PrecipKind = PrecipKind.RAIN,
        revision: Long = 1,
        rule: (Double) -> Double,
    ) =
        InventedRain(lastScan = storm(scan), revision = revision, kind = kind) { _, _, t ->
            rule(t + (storm(scan) - storm("8:00")) / 60_000.0)
        }

    private fun story(r: RainOverTime) = RainStory.of(r, PLACE_X, PLACE_Y)

    private fun occasion(
        shown: String,
        now: String = shown,
        live: Boolean = true,
        nowcast: RainNowcast? = null,
        clock: PlaceClock = this.clock,
    ) = Occasion("Atlanta", clock, storm(now), storm(shown), live, nowcast)

    private fun say(r: RainOverTime, shown: String, o: Occasion = occasion(shown)) =
        HeadlineTeller().tell(story(r), o)

    @Test
    fun saysWhatFallsAndTheNextTrueChange() {
        val heavy = rain { if (it < 29) 1.4 else 3.3 }
        assertEquals("Light rain, heavy from 8:29", say(heavy, "8:20").text)
        assertEquals("Atlanta, 8:20 AM", say(heavy, "8:20").dateline)
        val dry = rain { if (it < 70) .2 else 1.5 }
        assertEquals("Dry until 9:10", say(dry, "8:20").text)
        val snow = rain("6:00", PrecipKind.SNOW) { if (it < -100) 2.4 else 1.3 }
        assertEquals("Snow, easing by 6:20", say(snow, "6:00").text)
        assertEquals("Light rain until 8:40", say(rain { if (it < 40) 1.5 else .0 }, "8:20").text)
        assertEquals("Heavy rain, easing by 8:31", say(rain { if (it < 31) 3.5 else 2.5 }, "8:20").text)
        assertEquals("Rain, very heavy from 8:33", say(rain { if (it < 33) 2.5 else 4.5 }, "8:20").text)
        assertEquals(
            "Dry until 8:30, then heavy rain",
            say(rain { if (it < 30) .1 else if (it < 34) 1.5 else 3.4 }, "8:20").text,
        )
    }

    @Test
    fun aQuietHourIsOneSentence() {
        assertEquals("Dry for the next hour", say(rain { .0 }, "8:20").text)
        assertEquals("Light rain for the next hour", say(rain { 1.5 }, "8:20").text)
        // Three quarters of an hour are known: nothing is promised.
        assertEquals("Dry", say(rain { .0 }, "8:35", occasion("8:35", "8:29", live = false)).text)
        // How long it stays heavy nobody can say for an hour.
        assertEquals("Heavy rain", say(rain { 3.5 }, "8:20").text)
    }

    @Test
    fun lightToSteadyIsNamedOnlyWhenNothingGreaterFollows() {
        val both = rain { if (it < 24) 1.5 else if (it < 32) 2.5 else 3.5 }
        assertEquals("Light rain, heavy from 8:32", say(both, "8:20").text)
        val one = rain { if (it < 24) 1.5 else 2.5 }
        assertEquals("Light rain, harder from 8:24", say(one, "8:20").text)
    }

    @Test
    fun theHeartOfAStormIsNotPromisedForLong() {
        assertEquals("Light rain", say(rain { if (it < 50) 1.5 else 3.5 }, "8:20").text)
        // Far ahead no single minute is claimed, and never the hour that has begun.
        assertEquals("Dry until 9:10", say(rain { if (it < 71.4) .0 else 1.5 }, "8:20").text)
    }

    @Test
    fun tremblingRainDoesNotMakeTheWordsTremble() {
        val r = rain { 2.0 + .1 * kotlin.math.sin(it * 40) }
        assertTrue(story(r).spells.size <= 2)
        // A drop of one minute, a lull of three: no change.
        val holes = rain {
            if (it in 24.0..25.0) 3.4 else if (it in 40.0..43.0) .0 else 1.5
        }
        assertEquals(1, story(holes).spells.count { it.until > storm("8:20") })
        assertEquals("Light rain for the next hour", say(holes, "8:20").text)
    }

    @Test
    fun theSameMinuteIsNeverNowAndNext() {
        val r = rain { if (it < 29.4) 1.4 else if (it < 36.2) 3.3 else 4.4 }
        val s = story(r)
        val teller = HeadlineTeller()
        var before = ""
        var changes = 0
        var t = storm("8:20")
        while (t < storm("8:40")) {
            val h = teller.tell(s, Occasion("Atlanta", clock, storm("8:22"), t, live = false))
            h.change?.let { assertTrue(it.at > t) }
            assertFalse(h.text.endsWith(clock.short(t)))
            if (h.text != before) changes++
            before = h.text
            t += 5_000
        }
        assertEquals("light, heavy, very heavy", 3, changes)
    }

    @Test
    fun aNewScanDoesNotRewriteTheSentenceForAMinute() {
        val teller = HeadlineTeller()
        val o = occasion("8:22")
        assertEquals(
            "Light rain, heavy from 8:30",
            teller.tell(story(rain { if (it < 30) 1.4 else 3.3 }), o).text,
        )
        assertEquals(
            "Light rain, heavy from 8:30",
            teller.tell(story(rain("8:22", revision = 2) { if (it < 31.5) 1.4 else 3.3 }), o).text,
        )
        assertEquals(
            "Light rain, heavy from 8:34",
            teller.tell(story(rain("8:22", revision = 3) { if (it < 34) 1.4 else 3.3 }), o).text,
        )
    }

    @Test
    fun itIsSilentAboutWhatItCannotKnow() {
        assertEquals("No radar picture", HeadlineTeller().tell(null, occasion("8:20")).text)
        assertEquals(
            "The radar is on its way",
            HeadlineTeller().tell(null, occasion("8:20"), coming = true).text,
        )
        val blind = rain { Double.NaN }
        assertEquals("No radar here", say(blind, "8:20").text)
        assertFalse(say(blind, "8:20").spoken.contains("dry", ignoreCase = true))
        // It is dry now, and in five minutes nobody is looking.
        assertEquals("Dry", say(rain { if (it < 25) .0 else Double.NaN }, "8:20").text)
        val old = say(rain { 1.5 }, "8:45")
        assertEquals("Light rain at 8:20, radar 25 minutes old", old.text)
        assertNull(old.change)
        assertEquals("Light rain at 8:20, radar 3 hours old", say(rain { 1.5 }, "11:20").text)
        // Past the nowcast's hour there is nothing to say.
        assertEquals("No radar picture", say(rain { 1.5 }, "9:25", occasion("9:25", "8:22", false)).text)
    }

    @Test
    fun observedAndForecastAreToldApart() {
        val r = rain { if (it < 29) 1.4 else 3.3 }
        fun line(shown: String) = say(r, shown, occasion(shown, "8:22", live = false)).dateline
        assertEquals("Atlanta, radar at 8:05 AM", line("8:05"))
        assertEquals("Atlanta, forecast for 8:40 AM", line("8:40"))
        assertTrue(say(r, "8:20").spoken.endsWith("Forecast from the movement of the rain."))
        assertEquals(
            "Light rain, heavy from 8:29 AM. Forecast from the movement of the rain.",
            say(r, "8:20").spoken,
        )
        val today = Occasion("Atlanta", clock, storm("8:22") + 40 * 86_400_000L, storm("8:05"), false)
        assertEquals("Atlanta, January 9, 8:05 AM", HeadlineTeller().tell(story(r), today).dateline)
    }

    private fun served(vararg rate: Pair<Int, Double>, start: Int?, end: Int?) =
        RainNowcast(
            timeMillis = storm("8:20"),
            stepSeconds = 60,
            dbz = List(121) { 0.0 },
            snow = List(121) { false },
            rain =
                if (rate.all { it.second < .45 }) null
                else
                    RainEvent(
                        start?.let { storm("8:20") + it * 60_000L },
                        end?.let { storm("8:20") + it * 60_000L },
                        "moderate",
                        PrecipKind.RAIN,
                        rate.maxOf { it.second },
                    ),
            fetchedAt = storm("8:20"),
            rateMmH = List(121) { m -> rate.last { it.first <= m }.second },
            kinds = List(121) { PrecipKind.RAIN },
            hasTypedRates = true,
        )

    @Test
    fun mapAndAlertNameTheSameMinute() {
        val field = rain { if (it < 41) .0 else 1.5 }
        val agrees = served(0 to 0.0, 19 to 3.0, start = 19, end = null)
        assertEquals("Dry until 8:39", say(field, "8:21", occasion("8:21", nowcast = agrees)).text)
        val others = served(0 to 0.0, 35 to 3.0, start = 35, end = null)
        assertEquals(
            "Dry, rain possible from about 8:40",
            say(field, "8:21", occasion("8:21", nowcast = others)).text,
        )
        // The alert has warned, the map carries nothing here: said, with its doubt.
        assertEquals(
            "Dry, rain possible from about 8:55",
            say(rain { .0 }, "8:21", occasion("8:21", nowcast = others)).text,
        )
        // The alert was silent, the map brings rain.
        val dry = served(0 to 0.0, start = null, end = null)
        assertEquals(
            "Dry, rain possible from about 8:40",
            say(field, "8:21", occasion("8:21", nowcast = dry)).text,
        )
        val heavy = rain { if (it < 34) 1.5 else 3.5 }
        val nearly = served(0 to 1.0, 16 to 9.0, start = null, end = null)
        assertEquals(
            "Light rain, heavy from 8:36",
            say(heavy, "8:21", occasion("8:21", nowcast = nearly)).text,
        )
    }

    @Test
    fun theStepsAreThoseOfTheAlerts() {
        for (kind in listOf(PrecipKind.RAIN, PrecipKind.SNOW, PrecipKind.SLEET)) {
            var rate = .01
            while (rate < 60) {
                val step = RainSteps.strength(rate, kind).toInt()
                val alert =
                    when (rainIntensity(rate, kind)) {
                        null -> 0
                        RainIntensity.LIGHT -> 1
                        RainIntensity.MODERATE -> 2
                        RainIntensity.HEAVY -> 3
                    }
                assertEquals("$rate mm/h of $kind", alert, minOf(step, 3))
                rate *= 1.07
            }
            for (n in 1..4) assertEquals(n.toFloat(), RainSteps.strength(RainSteps.rate(n, kind), kind), 1e-4f)
        }
        assertTrue(RainSteps.strength(Double.NaN).isNaN())
    }

    @Test
    fun theClockIsThatOfThePlace() {
        val day = Instant.parse("2024-01-09T05:00:00Z").toEpochMilli()
        val h12 = clock
        val h24 = clock.copy(format = ClockFormat.H24)
        assertEquals("midnight", h12.short(day))
        assertEquals("00:00", h24.short(day))
        assertEquals("noon", h12.short(day + 12 * 3_600_000L))
        assertEquals("12:00", h24.short(day + 12 * 3_600_000L))
        assertEquals("12:05", h12.short(day + 5 * 60_000L))
        assertEquals("08:40", h24.short(storm("8:40")))
        assertEquals("8:40", h12.short(storm("8:40")))
        assertEquals("5:40", PlaceClock(ZoneId.of("America/Los_Angeles")).short(storm("8:40")))
        // The phone is in London, the place is not.
        assertEquals("8:40 AM EST", h12.copy(phoneZone = ZoneId.of("Europe/London")).full(storm("8:40")))
        assertEquals("8:40 AM", h12.copy(phoneZone = ZoneId.of("America/Detroit")).full(storm("8:40")))
        // Whole hours of the wall where the zone is off by half an hour.
        val delhi = PlaceClock(ZoneId.of("Asia/Kolkata"), ClockFormat.H24)
        assertEquals("19:00", delhi.short(delhi.ceil(storm("8:10"), 60)))
        assertEquals("18:30", delhi.short(delhi.floor(storm("8:10"), 30)))
        assertEquals("Dry until noon", say(rain("11:30") { if (it < 240) .0 else 1.5 }, "11:35").text)
    }

    @Test
    fun aChangeOfKindIsAChange() {
        val r =
            object : RainOverTime by rain(rule = { 1.5 }) {
                override fun kind(x: Double, y: Double, at: Long) =
                    if (at < storm("8:35")) PrecipKind.RAIN else PrecipKind.SNOW
            }
        assertEquals("Light rain, turning to snow by 8:35", say(r, "8:20").text)
        assertNotNull(say(r, "8:20").change)
        val snow =
            object : RainOverTime by rain(rule = { if (it < 35) .0 else 1.5 }) {
                override fun kind(x: Double, y: Double, at: Long) = PrecipKind.SNOW
            }
        assertEquals("Dry until 8:35, then light snow", say(snow, "8:20").text)
    }
}
