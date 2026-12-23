package zone.disinfo.wx.ui

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test
import zone.disinfo.wx.data.*

/** The server's odds, hazards and storm, read and worded. Friday December 18, 2026, 2:30 PM in New York. */
class OutlooksTest {
    private val now = at("2026-12-18T14:30-05:00[America/New_York]")
    private val clock = PlaceClock("America/New_York", now, Units.IMPERIAL)

    private fun at(text: String) = ZonedDateTime.parse(text).toInstant().toEpochMilli()

    private fun hours(n: Int) = now / 1000 + n * 3600L

    private fun forecast(extra: String, days: String = "[]") =
        WeatherParser.forecast(
            """{"tz":"America/New_York","hourly":{"start":${now / 1000 - 1800},"step":3600,"tmp":[40,41],
            "range":{"tmp":{"p10":[38,null],"p25":[39,39],"p75":[41,42],"p90":[42,44]}},"thunder":[15,null]},
            "daily":$days,$extra}"""
        )

    private fun odds(rain: String, snow: String) =
        """"odds":{"from":${hours(0)},"times":[${hours(3)},${hours(6)},${hours(9)}],
        "rain":{"chance":$rain,"range":[0.1,0.4,1.2]},"snow":{"chance":$snow,"range":[0.05,3.8,7.4]}}"""

    @Test
    fun oldServersWithoutTheNewFieldsStillParse() {
        val old = WeatherParser.forecast("""{"tz":"UTC","daily":[{"date":"2026-12-18","hi":40}]}""")
        assertNull(old.odds)
        assertNull(old.storm)
        assertNull(old.hazards)
        assertNull(old.days.single().highRange)
        assertTrue(hazardGroups(old, clock).isEmpty())
    }

    @Test
    fun malformedOddsAreAbsentRatherThanWrong() {
        assertNull(forecast(odds("""{"0.1":[0.2,0.4]}""", "{}")).odds)
        assertNull(forecast(""""odds":{"from":"soon","times":[]}""").odds)
        assertNull(forecast(""""storm":{"state":"mystery"},"everyday":null""").storm)
    }

    @Test
    fun hourlyAndDailyRangesAreRead() {
        val read =
            forecast(
                """"now":null""",
                """[{"date":"2026-12-19","hi":44,"lo":30,"hi_range":[41,47],"lo_range":[33,20],"freeze":20,"thunder":5}]""",
            )
        assertEquals(HourSpread(38.0, 39.0, 41.0, 42.0), read.hours.first().tempSpread)
        assertNull(read.hours[1].tempSpread)
        assertEquals(15.0, read.hours.first().thunder!!, 0.0)
        assertEquals(ValueRange(41.0, 47.0), read.days.single().highRange)
        assertNull("low above high is not a range", read.days.single().lowRange)
    }

    @Test
    fun theLargestAmountWithAnEvenChanceIsTheOneToSay() {
        val both =
            forecast(
                odds("""{"0.25":[0.1,0.5,0.9],"1":[0,0.1,0.55]}""", """{"1":[0.3,0.7,0.92],"3":[0.1,0.62,0.64],"6":[0,0.1,0.22]}""")
            )
        assertEquals(
            "65% chance of at least 3\" of snow by tonight",
            pickOdds(both.odds, clock)?.text,
        )
        val rain = forecast(odds("""{"0.1":[0.5,0.9,1.0],"0.25":[0,0.1,0.3]}""", """{"1":[0,0,0]}"""))
        assertEquals("30% chance of at least 0.25\" of rain by tonight", pickOdds(rain.odds, clock)?.text)
        assertNull(pickOdds(forecast(odds("""{"0.25":[0,0.1,0.1]}""", "{}")).odds, clock))
    }

    @Test
    fun aChanceIsNeverCertainEitherWay() {
        assertEquals("Over 95%", chanceText(1.0))
        assertEquals("Under 5%", chanceText(0.0))
        assertEquals("60%", chanceText(.58))
    }

    @Test
    fun oddsBlocksNeedEnoughFutureAndEnoughChance() {
        val f = forecast(odds("""{"0.1":[0.5,0.9,0.95],"2":[0,0,0.01]}""", """{"1":[0,0,0.02]}"""))
        val block = oddsBlocks(f.odds, clock).single()
        assertEquals("Rain", block.name)
        assertEquals("8 in 10 chance of 0.10\" to 1.20\"", block.range)
        assertEquals(listOf("0.1\" or more"), block.rows.map { it.amount })
        val later = PlaceClock("America/New_York", now + 5 * WX_HOUR, Units.IMPERIAL)
        assertTrue(oddsBlocks(f.odds, later).isEmpty())
    }

    @Test
    fun hazardsKeepOnlyWhatIsWorthAMention() {
        val f =
            forecast(
                """"everyday":{"hi_before":45,
                "thunder":[{"start":${hours(1)},"end":${hours(7)},"chance":7},{"start":${hours(60)},"end":${hours(66)},"chance":80},{"start":${hours(-1)},"end":${hours(5)},"chance":32}],
                "severe":[{"hazard":"wind","level":15,"chance":20,"start":${hours(-2)},"end":${hours(4)}}],
                "gusts":[{"start":${hours(10)},"chance":{"40":0.35,"50":0.02}}],
                "ice":[{"start":${hours(12)},"end":${hours(18)},"pct":25},{"start":${hours(18)},"end":${hours(24)},"pct":22},{"start":${hours(24)},"end":${hours(30)},"pct":8}],
                "to_snow":${hours(5)}}""",
                """[{"date":"2026-12-18","hi":46,"lo":40,"freeze":90},{"date":"2026-12-19","hi":44,"lo":30,"freeze":60},{"date":"2026-12-20","hi":30,"lo":10,"freeze":99},{"date":"2026-12-21","hi":28,"lo":8,"freeze":99}]""",
            )
        val groups = hazardGroups(f, clock).associate { it.name to it.lines }
        assertEquals(listOf("30%"), groups.getValue("Thunderstorms").map { it.value })
        assertTrue(groups.getValue("Damaging wind, within 25 miles").single().elevated)
        // This morning's is over, and a day that never thaws has no news in freezing.
        assertEquals(
            listOf("60%" to "tonight", "Over 95%" to "tomorrow night"),
            groups.getValue("Freeze").map { it.value to it.time },
        )
        assertTrue("Gusts over 40 mph" in groups && "Gusts over 50 mph" !in groups)
        assertEquals("Possible", groups.getValue("Ice (NOAA)").single().value)
        assertEquals("around this evening", groups.getValue("Rain turning to snow").single().time)
    }

    @Test
    fun aStormSaysWhatFellAndWhatIsLeft() {
        val on =
            forecast(
                """"storm":{"time":${hours(0) - 600},"state":"on","so":0.22,"come":[0.02,0.55,1.1],"starts":null,"ends":[${hours(3)},${hours(6)}],"heavy":"now","snow":null}"""
            )
        val facts = stormFacts(on.storm, clock).associateBy { it.label }
        assertEquals("0.2\"", facts.getValue("Rain so far").value)
        assertEquals(StormFact("Still to come", "0.6\"", "0\" to 1.1\""), facts["Still to come"])
        assertEquals("Now", facts.getValue("Heaviest").value)
        assertEquals("5 PM to 8 PM", facts.getValue("Ends").value)
        val old = PlaceClock("America/New_York", now + 5 * WX_HOUR, Units.IMPERIAL)
        assertTrue(stormFacts(on.storm, old).isEmpty())
    }

    @Test
    fun aMostlySnowStormTalksInSnow() {
        val soon =
            forecast(
                """"storm":{"time":${hours(0)},"state":"soon","so":0,"come":[0.1,0.4,0.7],"starts":[${hours(2)},${hours(4)}],"ends":[${hours(60)},${hours(66)}],"heavy":${hours(9)},"snow":{"so":null,"total":[0,6],"mostly":true}}"""
            )
        val facts = stormFacts(soon.storm, clock)
        assertEquals(listOf("Starts", "Snow in all", "Ends"), facts.map { it.label })
        assertEquals("Up to 6\"", facts[1].value)
        assertTrue(facts[2].value.startsWith("After Mon"))
    }

    @Test
    fun onlyNearAndRecentLightningIsNews() {
        val strike = Lightning(now - 60_000, 19.0, 247.0, true, true, 24.0, 38.0)
        val line = lightningLine(strike, Units.IMPERIAL, now)!!
        assertEquals("Lightning 12 mi WSW", line.title)
        assertEquals("moving this way; chance within 10 miles: 25% in 30 min, 40% in 1 h", line.detail)
        assertNull(lightningLine(strike.copy(km = 60.0), Units.IMPERIAL, now))
        assertNull(lightningLine(strike, Units.IMPERIAL, now + 20 * 60_000))
        assertEquals("Lightning within 1 mi", lightningLine(strike.copy(km = .4), Units.IMPERIAL, now)?.title)
    }

    @Test
    fun aChangeSinceTheLastVisitNamesTheBiggestOne() {
        fun days(high: Int, snow: Double) =
            forecast(
                """"now":null""",
                """[{"date":"2026-12-18","hi":60},{"date":"2026-12-19","hi":$high,"snow":$snow,"qpf":0.5}]""",
            )
        val morning = now - 6 * WX_HOUR
        val seen = rememberVisit(emptyList(), days(40, 3.4), morning)
        assertEquals(
            "Saturday's snow is up to 5.6\" from 3.4\" when you looked at 8 AM",
            changeSince(seen, days(34, 5.6), clock),
        )
        assertNull("a small change is no news", changeSince(seen, days(42, 3.6), clock))
        assertNull("nor is one from an hour ago", changeSince(listOf(SeenForecast(now - WX_HOUR, seen.single().days)), days(20, 0.0), clock))
        assertEquals("one visit per three hours", 1, rememberVisit(seen, days(1, 1.0), morning + WX_HOUR).size)
        assertEquals(2, rememberVisit(seen, days(1, 1.0), now).size)
        assertTrue(rememberVisit(seen, days(1, 1.0), now + 50 * WX_HOUR).size == 1)
    }

    @Test
    fun pollenNamesThePlantsAndSkipsOtherDays() {
        val report =
            OutlookParser.air(
                """{"air":{"aqi":112,"main":"o3","o3":{"aqi":112,"site":"CCNY","km":6.4}},"pollen":[{"date":"2026-12-18","tree":3,"grass":1,"weed":null,"plants":["Oak","Birch","Elm"]}]}"""
            )
        assertEquals("Moderate" to "Mostly oak and birch", pollenToday(report, "2026-12-18"))
        assertNull(pollenToday(report, "2026-12-19"))
        assertEquals("Unhealthy for sensitive groups", airWord(report.air!!.aqi))
        assertFalse(report.air!!.fineParticles)
        assertNull(OutlookParser.air("""{"air":null,"pollen":null}""").air)
    }
}
