package zone.disinfo.wx.ui.city

import java.time.LocalDate

/** What falls on a day: [kind] is "Rain", "Snow", "Ice" or "Storms". Not [sure]: it only may. [night]: not before it is dark. */
internal class DayFall(val kind: String?, val sure: Boolean, val now: Boolean = false, val night: Boolean = false) {
    companion object {
        val DRY = DayFall(null, true)
        /** The forecast says nothing of it. */
        val UNKNOWN = DayFall(null, false)
    }
}

/** The line over Ten days: when it falls next, and when again. It promises no dry day that the forecast does not. */
internal object TenDaysHead {
    private val NUMBERS = listOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")

    fun of(today: LocalDate, days: List<Pair<LocalDate, DayFall>>): List<String> {
        val sure = days.filter { (_, f) -> f.kind != null && f.sure }
        val maybe = days.filter { (_, f) -> f.kind != null && !f.sure }
        val told = days.none { (_, f) -> f === DayFall.UNKNOWN }
        val (day, fall) = sure.firstOrNull() ?: run {
            maybe.firstOrNull()?.let { (day, f) -> return listOf("Maybe ${f.kind!!.lowercase()}", on(day, today, f)) }
            val whole = days.size > 1 && days.last().first == days[0].first.plusDays(days.size - 1L)
            return listOf(if (told && whole) "Dry for ${NUMBERS[days.size - 2]} days" else PageLie.TEN_DAYS)
        }
        val kinds = sure.map { it.second.kind }.distinct()
        if (sure.size > 3 && sure.size * 2 > days.size && kinds.size == 1) return listOf("${kinds[0]} on most days")
        if (day > today.plusDays(1)) return listOf(if (told && maybe.none { it.first < day }) "Next ${fall.kind!!.lowercase()}" else fall.kind!!, on(day, today, fall))
        fun then(next: Pair<LocalDate, DayFall>) = "${if (next.second.kind == fall.kind) "again" else next.second.kind!!.lowercase()} ${on(next.first, today, next.second)}"
        val rest = sure.getOrNull(1)?.let(::then) ?: maybe.firstOrNull { it.first > day }?.let { "maybe ${then(it)}" } ?: if (told && days.last().first > day.plusDays(2)) "then dry" else null
        val first = "${fall.kind} ${on(day, today, fall)}"
        return if (rest == null) listOf(first) else listOf("$first,", rest)
    }

    private fun on(day: LocalDate, today: LocalDate, fall: DayFall): String {
        if (day == today) return if (fall.now) "now" else if (fall.night) "tonight" else "today"
        val name = if (day == today.plusDays(1)) "tomorrow" else if (day < today.plusDays(7)) "on ${PageWords.name(day)}" else "next ${PageWords.name(day)}"
        return if (fall.night) "$name night" else name
    }
}
