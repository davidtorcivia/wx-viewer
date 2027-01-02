package zone.disinfo.wx.dress

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong
import org.json.JSONArray
import org.json.JSONObject
import zone.disinfo.wx.city.all
import zone.disinfo.wx.city.real
import zone.disinfo.wx.city.whole
import zone.disinfo.wx.city.word

/** By what a day comes round. None of them knows a place or a zone: a date is that of whoever asks. */
internal sealed interface DayRule {
    fun isOn(date: LocalDate): Boolean

    /** The same day every year. The 29th of February is there in leap years only. */
    data class Yearly(val day: MonthDay) : DayRule {
        override fun isOn(date: LocalDate) = MonthDay.from(date) == day
    }

    /** The [n]th [weekday] of a month, 0 a Sunday; the last one if [n] is -1. A month without a fifth one passes it over. */
    data class Nth(val month: Int, val weekday: Int, val n: Int) : DayRule {
        override fun isOn(date: LocalDate) = date.monthValue == month && date.dayOfWeek.value % 7 == weekday &&
            if (n < 0) date.plusWeeks(1).monthValue != month else (date.dayOfMonth - 1) / 7 + 1 == n
    }

    /** So many [days] after the Easter Sunday of the western churches, or before it if they are below nought. */
    data class Easter(val days: Int) : DayRule {
        override fun isOn(date: LocalDate) = sunday(date.year).plusDays(days.toLong()) == date

        companion object {
            /** Easter Sunday of a [year] of our calendar: the reckoning of Meeus, Jones and Butcher, which needs no table. */
            fun sunday(year: Int): LocalDate {
                val a = year % 19
                val b = year / 100
                val c = year % 100
                val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
                val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
                val m = (a + 11 * h + 22 * l) / 451
                val n = h + l - 7 * m + 114
                return LocalDate.of(year, n / 31, n % 31 + 1)
            }
        }
    }

    /** Days that no rule gives, told one by one. */
    data class Dates(val all: Set<LocalDate>) : DayRule {
        override fun isOn(date: LocalDate) = date in all
    }
}

/**
 * A [day], or the part of it between the clocks [from] and [to], 0 to 24. Where [to] is not after [from], it goes on past midnight and ends on the next day.
 *
 * It begins and ends with a whole hour of the clock: an hour is kept if it is when it begins. So nobody comes or goes in the middle of one.
 */
internal data class DressRule(val day: DayRule, val from: Double = 0.0, val to: Double = 24.0) {
    private val passesMidnight get() = to <= from

    fun isOn(date: LocalDate, clock: Double): Boolean = floor(clock).let { hour ->
        if (passesMidnight) hour >= from && day.isOn(date) || hour < to && day.isOn(date.minusDays(1))
        else hour >= from && hour < to && day.isOn(date)
    }

    /** From when to when it holds if it begins on [date]; null if it does not. */
    fun span(date: LocalDate): DressSpan? =
        if (day.isOn(date)) DressSpan(at(date, from), at(if (passesMidnight) date.plusDays(1) else date, to)).takeIf { it.from < it.until } else null

    /** The first whole hour that does not lie before [clock]. */
    private fun at(date: LocalDate, clock: Double): LocalDateTime = date.atStartOfDay().plusHours(ceil(clock).toLong())
}

/** By the clock on the wall; [until] does not belong to it. */
internal data class DressSpan(val from: LocalDateTime, val until: LocalDateTime)

/** The hours of one page as the press counts them: hour 0 begins at [start], in milliseconds of the epoch, and the clock on the wall is that of [zone], the place's own. */
internal data class PageHours(val start: Long, val zone: ZoneId, val length: Int = MOST) {
    /** The date and the clock on the wall at [hour]. */
    fun at(hour: Double): LocalDateTime = Instant.ofEpochMilli(start + (hour * HOUR).roundToLong()).atZone(zone).toLocalDateTime()

    fun hourOf(time: LocalDateTime): Double = (time.atZone(zone).toInstant().toEpochMilli() - start).toDouble() / HOUR

    companion object {
        /** Ten days, the longest page that there is. */
        const val MOST = 240
        private const val HOUR = 3_600_000.0
    }
}

/**
 * When a dress is worn: the `on` of its line in the catalogue. It answers for a date and a clock, and for a whole page. Nothing in it asks what day it is today or where the phone is:
 * docs/holidays.md.
 */
internal data class DressDays(val rules: List<DressRule>) {
    fun isOn(date: LocalDate, clock: Double): Boolean = rules.any { it.isOn(date, clock) }

    /** All that lies between [from] and [until], the earliest first, each as long as it is. */
    fun spans(from: LocalDateTime, until: LocalDateTime): List<DressSpan> {
        // What has begun yesterday may still be going on.
        val first = from.toLocalDate().minusDays(1)
        return (0..ChronoUnit.DAYS.between(first, until.toLocalDate())).flatMap { i -> rules.mapNotNull { it.span(first.plusDays(i)) } }
            .filter { it.until > from && it.from < until }.sortedBy { it.from }
    }

    /** The next moment from [from] on at which it is worn, [from] itself if it is now; null if there is none before [until]. */
    fun next(from: LocalDateTime, until: LocalDateTime): LocalDateTime? = spans(from, until).firstOrNull()?.let { maxOf(it.from, from) }

    /** The same on a page, as the number of its hour. */
    fun next(page: PageHours): Double? = next(page.at(0.0), page.at(page.length.toDouble()))?.let { maxOf(0.0, page.hourOf(it)) }

    /** For every hour of [page], yes or no. Reckoned once, so that the press may ask with every picture. */
    fun on(page: PageHours): (Double) -> Boolean {
        val spans = spans(page.at(0.0), page.at(page.length.toDouble())).map { page.hourOf(it.from) to page.hourOf(it.until) }
        return { hour -> spans.any { (from, until) -> hour >= from && hour < until } }
    }

    companion object {
        private const val MOST = 12
        private const val MOST_DATES = 60
        private val KINDS = setOf("on", "nth", "easter", "dates")
        private val DATE = Regex("\\d{4}-\\d\\d-\\d\\d")
        private val DAY = Regex("\\d\\d-\\d\\d")

        /** Null if anything in it is not as it should be. A word that is not known here could mean "but not then", so it is not passed over. */
        fun read(list: JSONArray): DressDays? {
            val all = list.all<JSONObject>()?.takeIf { it.size in 1..MOST } ?: return null
            return DressDays(all.map { rule(it) ?: return null })
        }

        private fun rule(o: JSONObject): DressRule? {
            val words = o.keys().asSequence().toSet()
            val day = when ((words - setOf("from", "to")).singleOrNull()?.takeIf { it in KINDS }) {
                "on" -> DayRule.Yearly(o.word("on")?.takeIf(DAY::matches)?.let { told { MonthDay.parse("--$it") } } ?: return null)
                "nth" -> o.optJSONArray("nth")?.takeIf { it.length() == 3 }?.let { n ->
                    val many = (n.whole(2, -1..5L) ?: return null).toInt()
                    if (many == 0) return null
                    DayRule.Nth((n.whole(0, 1..12L) ?: return null).toInt(), (n.whole(1, 0..6L) ?: return null).toInt(), many)
                } ?: return null
                // From the first of January to the middle of July: further off it would be a day of another year.
                "easter" -> DayRule.Easter((o.whole("easter", -80..80L) ?: return null).toInt())
                "dates" -> {
                    val dates = o.optJSONArray("dates")?.all<String>()?.takeIf { it.size in 1..MOST_DATES } ?: return null
                    DayRule.Dates(dates.mapTo(LinkedHashSet()) { d -> d.takeIf(DATE::matches)?.let { told { LocalDate.parse(it) } } ?: return null })
                }
                else -> return null
            }
            val from = if ("from" in words) o.real("from", 0.0, 24.0)?.takeIf { it < 24 } ?: return null else 0.0
            val to = if ("to" in words) o.real("to", 0.0, 24.0)?.takeIf { it > 0 } ?: return null else 24.0
            return DressRule(day, from, to).takeIf { from != to }
        }

        private fun <T> told(read: () -> T): T? = try {
            read()
        } catch (_: DateTimeException) {
            null
        }
    }
}
