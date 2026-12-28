package zone.disinfo.wx.ui.city

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TenDaysTest {
    private val today = LocalDate.of(2023, 10, 18)
    private val dry = DayFall.DRY
    private val rain = DayFall("Rain", true)
    private val snow = DayFall("Snow", true)
    private val maybe = DayFall("Rain", false)

    private fun head(vararg falls: DayFall) = TenDaysHead.of(today, falls.mapIndexed { i, f -> today.plusDays(i.toLong()) to f }).joinToString(" / ")

    @Test
    fun theHeadSaysWhenItFallsNextAndWhenAgain() {
        assertEquals("Ten days", head())
        assertEquals("Dry for ten days", head(*Array(10) { dry }))
        assertEquals("Dry for four days", head(dry, dry, dry, dry))
        assertEquals("Rain tonight, / again on Sunday", head(DayFall("Rain", true, night = true), dry, dry, dry, rain, dry))
        assertEquals("Rain now, / then dry", head(DayFall("Rain", true, now = true, night = true), dry, dry, dry))
        assertEquals("Rain today, / snow tomorrow", head(rain, snow, dry, dry, dry))
        assertEquals("Next rain / next Wednesday", head(dry, dry, dry, dry, dry, dry, dry, rain, dry, dry))
        assertEquals("Snow on most days", head(snow, snow, dry, snow, snow))
    }

    /** What only may fall is never told as certain, and never passed over for a dry day. */
    @Test
    fun itPromisesNoDryDayThatTheForecastDoesNot() {
        assertEquals("Maybe rain / on Friday", head(dry, dry, maybe, dry))
        assertEquals("Rain today, / maybe again on Saturday", head(rain, dry, dry, maybe, dry))
        assertEquals("Rain / on Saturday", head(dry, dry, maybe, rain, dry))
        assertEquals("Ten days", head(dry, dry, DayFall.UNKNOWN, dry))
        assertEquals("Rain today", head(rain, dry, dry, DayFall.UNKNOWN))
        assertEquals("Rain today", head(rain, dry, dry))
    }

    @Test
    fun itIsTrueToEveryForecast() {
        assertEquals(listOf("Rain tonight,", "again on Sunday"), WordDays.all[0].story.tenDays)
        for (of in WordDays.all + List(400, WordDays::chance)) {
            val says = of.story.tenDays.joinToString(" ")
            val days = of.story.days.mapNotNull { it.says }.joinToString(" ").lowercase()
            assertTrue("${of.name}: $says", of.story.tenDays.size in 1..2 && "null" !in says)
            if ("snow" in says.lowercase()) assertTrue("${of.name}: $says; $days", "snow" in days || of.story.days.any { d -> d.facts.any { "snow" in it.name.lowercase() } })
            if ("dry for" in says.lowercase()) assertTrue("${of.name}: $says; $days", listOf("rain", "snow", "storm", "shower", "ice", "drizzle").none { it in days })
        }
    }

    @Test
    fun allTenDaysAreSeenAtOnceAndEveryRowHasRoomForItsWords() {
        fun fit(w: Float, h: Float, type: Float) = PageLie.fit(w, h, 28f, 16f, type, false, WordDays.all[0].story.stops, { text, size, _ -> text.length * size * .5f })
        for ((w, h) in listOf(412f to 892f, 360f to 780f, 393f to 852f, 360f to 640f, 892f to 412f, 820f to 1180f)) for (type in listOf(1f, 1.15f)) {
            val lie = fit(w, h, type)
            val at = DaysLie(lie, 10, if (lie.low) 0f else 70f * lie.letters)
            if (type == 1f) assertTrue("$w x $h", at.isWhole)
            assertTrue("$w x $h", at.printBroad(104, lie.letters) in 48..at.each.toInt() && at.printHigh >= 20)
            assertTrue("$w x $h", at.high >= at.least && at.foot > at.top && at.left + at.columns * at.each <= w)
            assertEquals("$w x $h", 10, minOf(10, at.rows * at.columns))
            if (!at.isBeside) assertTrue("$w x $h: the foot stays free", at.foot <= lie.foot + lie.reel + lie.links)
        }
        for (n in 0..10) assertTrue(DaysLie(fit(412f, 892f, 1f), n, 70f).high > 0)
        // Very large letters: the page is pulled, and nothing is squeezed.
        assertTrue(DaysLie(fit(412f, 892f, 2f), 10, 70f).run { isStacked && !isWhole && high >= least })
    }

    @Test
    fun thePrintOfADayHasTheSkyOfItsOwnHours() {
        for (of in WordDays.all + List(400, WordDays::chance)) for ((i, day) in of.story.days.withIndex()) {
            val sky = checkNotNull(day.sky)
            assertEquals("${of.name}, ${day.short}", if (day.from == 0) of.story.sky.start else PageDay.DAWN.toDouble(), sky.start, 0.0)
            assertTrue("${of.name}, ${day.short}: ${sky.until} hours", sky.until >= 1 && (day.from == 0 || sky.until >= 15))
            // The last hour goes over into one that this print no longer has.
            for (h in 0 until sky.until.toInt() - 1) assertEquals("${of.name}, ${day.short}, hour $h", of.story.sky.weather(day.from + h + .5), sky.weather(h + .5))
            if (i > 0) assertEquals("the sun of its own day", of.story.sky.days[i + ChronoUnit.DAYS.between(of.story.days[0].day.plusDays(i.toLong()), day.day).toInt()], sky.days[0])
        }
    }

    @Test
    fun todayHasAHighAndALowAsLongAsItsHoursSayThem() {
        for (of in WordDays.all + List(400, WordDays::chance)) of.story.days.firstOrNull()?.takeIf { of.story.hours.size > 12 && of.story.hours.all { h -> h.number != null } }?.let {
            assertNotNull("${of.name}: high", it.high)
            assertNotNull("${of.name}: low", it.low)
        }
    }
}
