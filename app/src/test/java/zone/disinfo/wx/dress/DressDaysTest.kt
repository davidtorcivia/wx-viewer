package zone.disinfo.wx.dress

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** On which days and hours a dress is worn. */
class DressDaysTest {
    private fun days(text: String) = checkNotNull(DressDays.read(JSONArray(text))) { text }
    private fun date(text: String) = LocalDate.parse(text)
    private fun DressDays.all(year: Int) = generateSequence(LocalDate.of(year, 1, 1)) { it.plusDays(1) }.takeWhile { it.year == year }.filter { isOn(it, 12.0) }.map { "$it" }.toList()

    private val newYear = days("""[{"on": "12-31"}, {"on": "01-01", "to": 3}]""")
    private val halloween = days("""[{"on": "10-31"}]""")

    /** The hour of a page that begins with this hour of the clock on the wall of [zone]. */
    private fun page(start: String, zone: String, length: Int = 48) = ZoneId.of(zone).let { PageHours(LocalDateTime.parse(start).atZone(it).toInstant().toEpochMilli(), it, length) }

    @Test
    fun aDayOfTheYearAndOneThatOnlyLeapYearsHave() {
        for (year in 2026..2036) {
            assertEquals(listOf("$year-10-31"), halloween.all(year))
            assertEquals(if (year in setOf(2028, 2032, 2036)) listOf("$year-02-29") else emptyList(), days("""[{"on": "02-29"}]""").all(year))
            assertEquals(listOf("$year-12-24", "$year-12-25"), days("""[{"on": "12-24"}, {"on": "12-25"}]""").all(year))
        }
    }

    @Test
    fun theFourthThursdayAndTheLastMonday() {
        val thanksgiving = days("""[{"nth": [11, 4, 4]}]""")
        assertEquals(listOf("2026-11-26", "2027-11-25", "2028-11-23", "2029-11-22", "2030-11-28"), (2026..2030).flatMap { thanksgiving.all(it) })
        val memorial = days("""[{"nth": [5, 1, -1]}]""")
        assertEquals(listOf("2027-05-31", "2028-05-29", "2029-05-28"), (2027..2029).flatMap { memorial.all(it) })
        // February 2032 has five Sundays, for it is a leap year that begins so; other years have four.
        val last = days("""[{"nth": [2, 0, -1]}]""")
        val fifth = days("""[{"nth": [2, 0, 5]}]""")
        assertEquals(listOf("2031-02-23", "2032-02-29", "2033-02-27"), (2031..2033).flatMap { last.all(it) })
        assertEquals(listOf("2032-02-29"), (2031..2033).flatMap { fifth.all(it) })
    }

    @Test
    fun easterOfTenYearsAndMardiGras() {
        val sundays = listOf("2027-03-28", "2028-04-16", "2029-04-01", "2030-04-21", "2031-04-13", "2032-03-28", "2033-04-17", "2034-04-09", "2035-03-25", "2036-04-13")
        assertEquals(sundays, (2027..2036).flatMap { days("""[{"easter": 0}]""").all(it) })
        val tuesdays = (2027..2030).flatMap { days("""[{"easter": -47}]""").all(it) }
        assertEquals("2028 and 2032 have a 29th of February between", listOf("2027-02-09", "2028-02-29", "2029-02-13", "2030-03-05"), tuesdays)
        // The earliest and the latest that there can be.
        assertEquals(date("1818-03-22"), DayRule.Easter.sunday(1818))
        assertEquals(date("2038-04-25"), DayRule.Easter.sunday(2038))
    }

    @Test
    fun daysToldOneByOne() = assertEquals(listOf("2027-02-06"), days("""[{"dates": ["2027-02-06", "2028-01-26"]}]""").all(2027))

    @Test
    fun theNewYearPassesMidnight() {
        for (rule in listOf(newYear, days("""[{"on": "12-31", "to": 3, "from": 18}]"""))) {
            assertTrue(rule.isOn(date("2027-12-31"), 18.0))
            assertTrue(rule.isOn(date("2027-12-31"), 23.99))
            assertTrue(rule.isOn(date("2028-01-01"), 0.0))
            assertTrue(rule.isOn(date("2028-01-01"), 2.99))
            assertFalse("until three, and not at three", rule.isOn(date("2028-01-01"), 3.0))
            assertFalse(rule.isOn(date("2028-01-01"), 18.0))
            assertFalse(rule.isOn(date("2027-12-30"), 23.5))
            val on = rule.on(page("2027-12-31T17:00", "America/New_York"))
            assertEquals((1..9).toList(), (0..47).filter { on(it.toDouble()) }.filter { it > 0 })
            assertTrue(on(9.99))
            assertFalse(on(10.0))
        }
        assertFalse("only the night, not the morning before it", days("""[{"on": "12-31", "from": 18, "to": 3}]""").isOn(date("2027-12-31"), 1.0))
    }

    @Test
    fun whatHasBegunYesterdayIsStillWornOnAPageThatBeginsAfterMidnight() {
        for (rule in listOf(newYear, days("""[{"on": "12-31", "from": 18, "to": 3}]"""))) {
            val page = page("2028-01-01T01:00", "America/Chicago")
            assertEquals(0.0, rule.next(page)!!, 0.0)
            assertEquals(listOf(0, 1), (0..47).filter { rule.on(page)(it.toDouble()) })
            assertNull(rule.next(page("2028-01-01T03:00", "America/Chicago")))
        }
    }

    @Test
    fun theDayIsThatOfThePlaceAndNotThatOfThePhone() {
        // One moment: in Honolulu it is the evening of the 30th, in New York the 31st has begun, in Tokyo half of it is over.
        val moment = Instant.parse("2027-10-31T05:00:00Z").toEpochMilli()
        fun first(zone: String) = halloween.next(PageHours(moment, ZoneId.of(zone), 48))
        assertEquals(5.0, first("Pacific/Honolulu")!!, 0.0)
        assertEquals(0.0, first("America/New_York")!!, 0.0)
        val tokyo = halloween.on(PageHours(moment, ZoneId.of("Asia/Tokyo"), 48))
        assertEquals((0..9).toList(), (0..47).filter { tokyo(it.toDouble()) })
        val honolulu = halloween.on(PageHours(moment, ZoneId.of("Pacific/Honolulu"), 48))
        assertEquals((5..28).toList(), (0..47).filter { honolulu(it.toDouble()) })
        // Hours of the clock that are no whole hours of the world's.
        val kolkata = halloween.on(PageHours(moment, ZoneId.of("Asia/Kolkata"), 48))
        assertTrue(kolkata(13.49))
        assertFalse(kolkata(13.5))
        assertEquals("nor does a page that begins at half past have another midnight", 13.5, halloween.on(PageHours(moment, ZoneId.of("Asia/Kolkata"), 48)).let { on -> (0 until 480).first { !on(it / 10.0) } / 10.0 }, 0.0)
    }

    @Test
    fun anHourThatComesTwiceOrNotAtAllMovesNothing() {
        // On the 7th of November 2027 the clocks of New York go back at two, on the 14th of March they go on.
        for ((day, hours) in listOf("2027-11-07" to 25, "2027-03-14" to 23)) {
            val rule = days("""[{"dates": ["$day"]}]""")
            val page = page("${date(day).minusDays(1)}T12:00", "America/New_York", 72)
            val on = rule.on(page)
            assertEquals(hours, (0 until 72).count { on(it.toDouble()) })
            for (h in 0 until 72) assertEquals("$day, $h", page.at(h.toDouble()).toLocalDate() == date(day), on(h.toDouble()))
        }
    }

    @Test
    fun thePageSaysYesExactlyWhereTheDateAndTheClockDo() {
        val rules = listOf(newYear, halloween, days("""[{"on": "12-31", "from": 17.5, "to": 2.25}, {"nth": [1, 6, 1], "from": 9}]"""), days("""[{"easter": 280}, {"on": "01-02"}]""".replace("280", "80")))
        for (rule in rules) for (zone in listOf("America/Denver", "Asia/Kolkata", "Pacific/Kiritimati", "UTC")) {
            val page = page("2027-12-27T13:00", zone, 240)
            val on = rule.on(page)
            for (quarter in 0 until 960) {
                val at = page.at(quarter / 4.0)
                assertEquals("$rule $zone $at", rule.isOn(at.toLocalDate(), at.hour + at.minute / 60.0), on(quarter / 4.0))
            }
        }
    }

    /** A rule may tell a part of an hour. Nobody comes or goes in the middle of one for it. */
    @Test
    fun theAnswerChangesAtWholeHoursOfTheClock() {
        fun hours(rule: String) = days(rule).on(page("2027-10-31T00:00", "America/New_York")).let { on -> (0 until 480).filter { on(it / 10.0) }.map { it / 10.0 } }
        fun tenths(from: Int, until: Int) = (from * 10 until until * 10).map { it / 10.0 }
        assertEquals(tenths(14, 24), hours("""[{"on": "10-31", "from": 13.9}]"""))
        assertEquals("of the hour that has begun the rest belongs to it", tenths(18, 26), hours("""[{"on": "10-31", "from": 17.5, "to": 1.6}]"""))
        assertEquals("less than an hour in the middle of one is none", tenths(0, 0), hours("""[{"on": "10-31", "from": 13.2, "to": 13.8}]"""))
    }

    @Test
    fun theNearestComingDay() {
        fun at(text: String) = LocalDateTime.parse(text)
        assertEquals(at("2027-10-31T00:00"), halloween.next(at("2027-10-17T00:00"), at("2027-10-31T00:01")))
        assertNull("what begins when it ends does not count", halloween.next(at("2027-10-17T00:00"), at("2027-10-31T00:00")))
        assertEquals("it is now", at("2027-10-31T21:15"), halloween.next(at("2027-10-31T21:15"), at("2028-10-01T00:00")))
        assertEquals("the next year's", at("2028-10-31T00:00"), halloween.next(at("2027-11-01T00:00"), at("2028-11-01T00:00")))
        assertEquals("over the end of the year", at("2027-12-31T00:00"), newYear.next(at("2027-12-20T00:00"), at("2028-01-10T00:00")))
        // Ten days of a page reach from before Christmas to after New Year.
        val page = page("2027-12-23T18:00", "America/Los_Angeles", 240)
        val christmas = days("""[{"on": "12-24"}, {"on": "12-25"}]""")
        assertEquals(6.0, christmas.next(page)!!, 0.0)
        assertEquals(174.0, newYear.next(page)!!, 0.0)
        assertNull(halloween.next(page))
        assertNull("a shorter page ends before", newYear.next(page.copy(length = 48)))
    }

    /** The same list that scripts/ci/test_dresses.py holds the tool against. */
    @Test
    fun onlyRulesThatAreWrittenRightAreRead() {
        val told = JSONObject(File("../scripts/ci/fixtures/dress-days.json").readText())
        fun all(name: String) = told.getJSONArray(name).let { l -> List(l.length()) { l.get(it) } }
        for (rule in all("good")) assertNotNull("$rule", DressDays.read(rule as JSONArray))
        for (rule in all("bad")) assertNull("$rule", (rule as? JSONArray)?.let(DressDays::read))
        assertEquals(DressRule(DayRule.Nth(11, 4, 4)), days("""[{"nth": [11, 4, 4]}]""").rules.single())
    }
}
