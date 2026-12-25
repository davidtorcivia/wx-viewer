package zone.disinfo.wx.ui.city

import java.time.LocalDate
import org.junit.Assert.assertEquals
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
    fun everyDayHangsInOneRowAndTheRowsAreFull() {
        for (lie in listOf(PageLie(412f, 892f, 0f, 0f, 1f), PageLie(360f, 640f, 0f, 0f, 1f), PageLie(360f, 640f, 0f, 0f, 1.3f), PageLie(412f, 892f, 0f, 0f, 2f), PageLie(892f, 412f, 0f, 0f, 1f), PageLie(820f, 1180f, 0f, 0f, 1f))) for (n in 0..10) {
            val rows = DayRows.of(lie, n)
            assertEquals(n, rows.rows.sum())
            assertTrue(rows.least <= rows.most && rows.rows.indices.all { rows.rows[it] in 1..rows.columns(it) })
            assertEquals((0 until n).toList(), rows.rows.indices.flatMap { r -> (rows.first[r] until rows.first[r + 1]).filter { rows.of(it) == r } })
        }
        assertEquals(listOf(2, 3, 3, 2), DayRows.of(PageLie(412f, 892f, 0f, 0f, 1f), 10).rows)
        assertEquals(listOf(5, 5), DayRows.of(PageLie(892f, 412f, 0f, 0f, 1f), 10).rows)
    }
}
