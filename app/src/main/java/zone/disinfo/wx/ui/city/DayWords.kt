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
            Weather.Rain -> if (SkyRule.windy(d.windMph, d.gustMph)) "Rain and wind" else if (d.precipIn != null && wet < .1) "A little rain" else "Rain"
            else -> null
        }
        if (falls != null) return Sums(falls, chance)
        if (chance >= 30) return Sums(if (SkyRule.snow(d)) "Maybe some snow" else if ((d.thunder ?: 0.0) >= 40) "Maybe a storm" else "Maybe a shower", chance)
        val night = next?.nightPop?.roundToInt() ?: 0
        if (night >= 50) return Sums(if (SkyRule.snow(next!!) && next.precipType != "rain") "Snow at night" else "Rain at night", night)
        val cloud = d.cloud
        return Sums(
            when (sky.weather) {
                Weather.Wind -> "Strong wind"
                Weather.Heat -> "Very hot"
                else -> when {
                    cloud == null -> null
                    sky.weather == Weather.Clear -> "Sun all day"
                    cloud < 45 -> "Sun and some cloud"
                    cloud < SkyRule.CLOSED -> "More cloud than sun"
                    cloud < 80 -> "Mostly gray"
                    else -> "Gray all day"
                }
            },
            null,
        )
    }

    private fun byHours(day: LocalDate): String? {
        fun date(h: StoryHour) = Instant.ofEpochMilli(h.time).atZone(zone).toLocalDate()
        val all = hours.indices.filter { date(hours[it]) == day }
        val first = all.firstOrNull() ?: return null
        val end = all.last() + 1
        // Whole: from midnight or from now, and to midnight.
        if (all.any { hours[it].told == null } || first > 0 && date(hours[first - 1]) == day) return null
        if (Instant.ofEpochMilli(hours[end - 1].time + HOUR).atZone(zone).toLocalDate() == day) return null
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
        val whole = hours[first].night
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
            run.first == first && run.last + 1 == end -> "${kinds[0]} all day"
            // A fog of the morning: when it goes is what one wants to know.
            run.first == first || kinds[0] == "Fog" && hours[run.first].night && !hours[minOf(run.last + 1, hours.lastIndex)].night -> "${kinds[0]} until $b"
            run.last + 1 == end -> "${kinds[0]} from $a"
            run.first == run.last && kinds[0] == "Rain" -> "A shower at $a"
            else -> "${kinds[0]} $a to $b"
        }
    }

    /** The cover of clouds that most of these hours have. */
    private fun cover(of: List<Int>): Weather = of.map {
        when (hours[it].sky.weather) {
            Weather.Clear, Weather.Snowy, Weather.Heat -> Weather.Clear
            Weather.Few, Weather.Wind -> Weather.Few
            else -> Weather.Overcast
        }
    }.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key

    private companion object {
        const val HOUR = 3_600_000L
    }
}
