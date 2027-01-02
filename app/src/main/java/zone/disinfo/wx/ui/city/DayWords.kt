package zone.disinfo.wx.ui.city

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.WeatherDay

/**
 * Whole days in words. A day whose every hour is told speaks by its hours, as the pages of those hours do ("Rain from 8 PM"); the others by the sums of the
 * daily forecast ("Rain, 80%"), of which the picture shows what is more likely than not. A chance of three in ten and more is never left out.
 */
internal class DayWords(private val words: PageWords, private val hours: List<StoryHour>, private val zone: ZoneId, private val units: DisplayUnits) {
    private class Sums(val says: String?, val chance: Int?)

    /** For Ten days. Null: nothing is told but the temperatures. */
    fun says(day: LocalDate, d: WeatherDay, next: WeatherDay?): String? = byHours(day) ?: sums(d, next).run { listOfNotNull(says, chance?.let { "$it%" }).joinToString(", ") }.ifEmpty { null }

    /** What falls on this day, as [says] tells it. A rain that only runs out in its early hours belongs to the night before. */
    fun falls(day: LocalDate, d: WeatherDay, next: WeatherDay?): DayFall {
        val whole = wholeDay(day)
        val chance = d.pop
        val maybe = if (chance == null && d.precipIn == null && whole == null) DayFall.UNKNOWN else if ((chance ?: 0.0) >= MAYBE) DayFall(if (SkyRule.snow(d)) "Snow" else "Rain", sure = false) else DayFall.DRY
        if (whole != null) {
            val all = runs(whole.first, whole.last + 1) { it in SkyRule.FALLS }
            val run = all.firstOrNull { it.first > whole.first || whole.first == 0 || it.count() >= 8 || hours[whole.first - 1].sky.weather !in SkyRule.FALLS }
            if (run == null) return if (all.isEmpty()) maybe else DayFall.DRY
            return DayFall(kinds(run).first().let { if (it == "Drizzle") "Rain" else it }, sure = true, now = run.first == 0, night = day == date(hours[0]) && hours[run.first].night)
        }
        val kind = when (SkyRule.day(d).weather) {
            Weather.Snow -> "Snow"
            Weather.Ice -> "Ice"
            Weather.Thunder -> "Storms"
            Weather.Rain, Weather.Drizzle -> "Rain"
            else -> return if (maybe === DayFall.DRY && (next?.nightPop ?: 0.0) >= 50) DayFall(if (SkyRule.snow(next!!) && next.precipType != "rain") "Snow" else "Rain", sure = true, night = true) else maybe
        }
        return DayFall(kind, sure = true)
    }

    /** For the page of the day, whose number is the high. */
    fun page(name: String, d: WeatherDay, next: WeatherDay?): PageWords.Said {
        val sums = sums(d, next)
        val low = d.lowF?.let { "Low ${PageWords.degrees(units.toTemp(it).roundToInt())}." }
        return PageWords.Said(listOfNotNull(sums.says, name), listOfNotNull(low, sums.chance?.let { "$it% chance." }).joinToString(" ").ifEmpty { null })
    }

    private fun sums(d: WeatherDay, next: WeatherDay?): Sums {
        val chance = d.pop?.roundToInt() ?: 0
        val wet = d.precipIn ?: 0.0
        val sky = SkyRule.day(d)
        val falls = when (sky.weather) {
            Weather.Snow -> if (wet - (d.snowIn ?: 0.0) / 10 >= .1 && (d.highF ?: 0.0) > 36) "Snow and rain" else if ((d.snowIn ?: 0.0) >= 6) "Heavy snow" else "Snow"
            Weather.Ice -> "Freezing rain"
            Weather.Thunder -> "Thunderstorms"
            Weather.Rain -> if (SkyRule.windy(d.windMph, d.gustMph)) "Rain and wind" else if (SkyRule.flakes(d)) "Rain and some snow" else if (d.precipIn != null && wet < .1) "A little rain" else "Rain"
            else -> null
        }
        if (falls != null) return Sums(falls, chance)
        if (chance >= MAYBE) return Sums(if (SkyRule.snow(d)) "Maybe some snow" else if ((d.thunder ?: 0.0) >= 40) "Maybe a storm" else "Maybe a shower", chance)
        val night = next?.nightPop?.roundToInt() ?: 0
        if (night >= 50) return Sums(if (SkyRule.snow(next!!) && next.precipType != "rain") "Snow at night" else "Rain at night", night)
        val cloud = d.cloud
        val breezy = (d.windMph ?: 0.0) >= 13
        return Sums(
            when (sky.weather) {
                Weather.Wind -> "Strong wind"
                Weather.Heat -> "Very hot"
                else -> when {
                    cloud == null -> null
                    sky.weather == Weather.Clear -> if (breezy) "Sun and a breeze" else "Sun all day"
                    cloud < 45 -> if (breezy) "Breezy, some cloud" else if (cloud < 20) "Mostly sunny" else "Sun and some cloud"
                    cloud < SkyRule.CLOSED -> "More cloud than sun"
                    cloud < 80 -> "Mostly gray"
                    else -> "Gray all day"
                }
            },
            null,
        )
    }

    private fun date(h: StoryHour) = Instant.ofEpochMilli(h.time).atZone(zone).toLocalDate()

    /** The hours of a day of which every one is told, from midnight or from now, and to midnight. */
    private fun wholeDay(day: LocalDate): IntRange? {
        val all = hours.indices.filter { date(hours[it]) == day }
        val first = all.firstOrNull() ?: return null
        if (all.any { hours[it].told == null } || first > 0 && date(hours[first - 1]) == day) return null
        return if (Instant.ofEpochMilli(hours[all.last()].time + HOUR).atZone(zone).toLocalDate() == day) null else first..all.last()
    }

    private fun byHours(day: LocalDate): String? {
        val all = (wholeDay(day) ?: return null).toList()
        val first = all.first()
        val end = all.last() + 1
        val falls = runs(first, end) { it in SkyRule.FALLS }
        val fog = runs(first, end) { it == Weather.Fog }.firstOrNull { it.last > it.first }
        val light = all.filter { !hours[it].night }
        if (falls.isNotEmpty()) {
            val rain = if (falls.size > 2) "${kinds(falls[0]).first()} on and off" else falls.map { span(it, first, end) }.let { all ->
                if (all.size == 2 && same(falls) && all.none { it.startsWith("A ") }) "${all[0]} and ${all[1].substringAfter(' ')}" else all.joinToString(", ") { if (it == all[0]) it else it.replaceFirstChar(Char::lowercase) }
            }
            // A night's rain does not hide the morning's fog.
            return if (fog != null && falls.size == 1 && fog.first > falls[0].first) "$rain, ${span(fog, first, end).replaceFirstChar(Char::lowercase)}" else rain
        }
        if (fog != null && fog.first == first || fog != null && light.isNotEmpty() && fog.last >= light.first()) return span(fog!!, first, end) + (light.filter { it > fog.last }.takeIf { it.isNotEmpty() }?.let { rest -> if (cover(rest) == Weather.Overcast) ", then gray" else ", then sun" }.orEmpty())
        runs(first, end) { it == Weather.Wind }.maxByOrNull { it.count() }?.takeIf { it.count() >= 3 }?.let { return span(it, first, end) }
        if (all.count { hours[it].sky.weather == Weather.Heat } >= 3) return "Very hot"
        if (light.isEmpty()) return when (cover(all)) {
            Weather.Clear -> "Clear"
            Weather.Few -> "Some cloud"
            else -> "Gray"
        } + if (first == 0) " tonight" else " all day"
        // Hours that begin after the first one begin at midnight, and in the far north a midnight can be light.
        val whole = first > 0 || hours[first].night
        val before = cover(light.take((light.size + 1) / 2))
        val after = cover(light.drop(light.size / 2))
        return when (before to after) {
            Weather.Clear to Weather.Clear -> if (whole) "Sun all day" else "Sun until dark"
            Weather.Few to Weather.Few -> "Sun and some cloud"
            Weather.Overcast to Weather.Overcast -> if (whole) "Gray all day" else "Gray until dark"
            Weather.Clear to Weather.Few -> "Sun, then some cloud"
            Weather.Clear to Weather.Overcast -> "Sun, then gray"
            Weather.Few to Weather.Clear -> "Some cloud, then sun"
            Weather.Few to Weather.Overcast -> "Some sun, then gray"
            Weather.Overcast to Weather.Few -> "Gray, then some sun"
            else -> "Gray, then sun"
        }
    }

    private fun runs(from: Int, end: Int, of: (Weather) -> Boolean): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (i in from until end) if (of(hours[i].sky.weather)) if (out.isNotEmpty() && out.last().last == i - 1) out[out.lastIndex] = out.last().first..i else out += i..i
        return out
    }

    /** What falls in a run, in its order; drizzle beside rain is rain. */
    private fun kinds(run: IntRange): List<String> {
        val all = run.map { hours[it].sky.weather }
        val rain = Weather.Rain in all || Weather.Thunder in all
        return all.map {
            when (it) {
                Weather.Thunder -> "Storms"
                Weather.Snow -> "Snow"
                Weather.Ice -> "Ice"
                Weather.Fog -> "Fog"
                Weather.Wind -> "Wind"
                else -> if (Weather.Thunder in all) "Storms" else if (rain) "Rain" else "Drizzle"
            }
        }.let { all -> all.filterIndexed { i, k -> i == 0 || all[i - 1] != k } }
    }

    private fun same(runs: List<IntRange>) = runs.map(::kinds).run { all { it.size == 1 && it == this[0] } }

    private fun span(run: IntRange, first: Int, end: Int): String {
        val kinds = kinds(run)
        val a = words.clock(hours[run.first].run { turns ?: time })
        val b = words.clock(hours.getOrNull(run.last + 1)?.turns ?: (hours[run.last].time + HOUR))
        if (kinds.size == 2) return "${kinds[0]}, then ${kinds[1].lowercase()}"
        if (kinds.size > 2) return kinds.distinct().run { dropLast(1).joinToString(", ") + " and " + last() }.lowercase().replaceFirstChar(Char::uppercase)
        return when {
            run.first == first && run.last + 1 == end -> "${kinds[0]} ${ofToday(hours[first].time)}"
            // A fog of the morning: when it goes is what one wants to know.
            run.first == first || kinds[0] == "Fog" && hours[run.first].night && !hours[minOf(run.last + 1, hours.lastIndex)].night -> "${kinds[0]} until $b"
            run.last + 1 == end -> "${kinds[0]} from $a"
            run.first == run.last && kinds[0] == "Rain" -> "A shower at $a"
            else -> "${kinds[0]} $a to $b"
        }
    }

    /** What goes on from this hour to midnight, by how much of the day is left. */
    private fun ofToday(time: Long) = when (Instant.ofEpochMilli(time).atZone(zone).hour) {
        in 0..9 -> "all day"
        in 10..16 -> "into the night"
        else -> "tonight"
    }

    /** The cover of clouds that most of these hours have. */
    private fun cover(of: List<Int>): Weather = of.map {
        when (hours[it].sky.weather) {
            Weather.Clear, Weather.Snowy, Weather.Heat -> Weather.Clear
            Weather.Few, Weather.Wind -> Weather.Few
            else -> Weather.Overcast
        }
    }.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key

    companion object {
        /** From how many in a hundred on the words say "Maybe". */
        const val MAYBE = 30

        private const val HOUR = 3_600_000L
    }
}
