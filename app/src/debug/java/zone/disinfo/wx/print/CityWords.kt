package zone.disinfo.wx.print

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import zone.disinfo.wx.city.press.Air
import zone.disinfo.wx.city.press.CityNumbers
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.Spell
import zone.disinfo.wx.city.press.Weather

/** What stands on the page at one hour. */
internal class Said(val headline: List<String>, val line: String)

/**
 * The sentences of the web page for the two days of a city's own example (`words.js` of the kit), and for a chosen weather. Only for the
 * debug screen: the finished page says what its forecast says. The example begins on a [DAY].
 */
internal class CityWords(private val numbers: CityNumbers, private val hours: Hours) {
    private class Hour(val clock: Int, val night: Boolean, val temperature: Int, val air: Air) {
        val wind = air.wind.roundToInt()
        val gust = (air.wind * 1.5).roundToInt()
    }

    private val facts = numbers.city
    private fun night(clock: Int) = clock < facts.sunrise || clock >= facts.sunset
    private val all = List(COUNT) { i ->
        val clock = hours.clock(i.toDouble()).toInt()
        Hour(clock, night(clock), (hours.temperature(i.toDouble()) ?: 0.0).roundToInt(), hours.air(i.toDouble()))
    }
    private val spells: List<Spell> = numbers.story.weather
    private val said = List(COUNT, ::say)

    fun at(stop: Int): Said = said[stop]

    fun temperature(stop: Int): Int = all[stop].temperature

    /** Everything it ever says: of every hour, and of every weather that can be chosen, by day and by night. A page has to have room for all of it. */
    fun all(): List<Said> = said + Weather.entries.flatMap { w -> listOf(facts.sunrise + 1, facts.sunset + 1).map { chosen(w, it) } }

    fun date(stop: Int): String = "${DAYS[(DAY + floor((stop + hours.start) / 24).toInt()) % 7]}, ${clock(all[stop].clock)}"

    fun chosen(weather: Weather, clock: Double): Said {
        val night = clock < facts.sunrise || clock >= facts.sunset
        val wind = Air.of(weather, AMOUNT).wind
        return Said(
            if (weather == Weather.Wind) listOf("Strong wind,", "gusts to ${(wind * 1.5).roundToInt()} mph")
            else listOf(now(weather, night), if (weather in STRONG) (if (night) "until morning" else "until evening") else if (night) "all night" else "and little wind"),
            "Wind ${wind.roundToInt()} mph.",
        )
    }

    fun chosenTemperature(weather: Weather, clock: Double): Int = when (weather) {
        Weather.Snow -> 29
        Weather.Snowy -> 24
        Weather.Ice -> 31
        Weather.Heat -> 94
        Weather.Smoke -> 81
        Weather.Wind -> 52
        Weather.Thunder -> 71
        Weather.Fog -> 46
        Weather.Rain -> 48
        Weather.Drizzle -> 50
        else -> 58
    } - if (clock < 7 || clock >= 19) 7 else 0

    private fun say(i: Int): Said {
        val h = all[i]
        val j = spells.indexOfLast { it.from <= i + .01 }.coerceAtLeast(0)
        val weather = spells[j].weather
        val next = spells.getOrNull(j + 1)?.takeIf { it.from < COUNT }
        val from = next?.let { clock((((it.from + .5).toInt() + hours.start.toInt()) % 24)) }
        val soon = next?.let { it.from - i } ?: 99.0
        val what = now(weather, h.night)
        val headline = when {
            next != null && weather in STRONG -> listOf(what, "until $from")
            next != null && soon <= 14 && next.weather in STRONG -> listOf("$what,", "${now(next.weather, false).lowercase()} from $from")
            next != null && soon <= 6 -> listOf("$what,", "${coming(next.weather, all[minOf(COUNT - 1, -floor(-next.from).toInt())].night)} from $from")
            weather == Weather.Wind -> listOf("$what,", "gusts to ${h.gust} mph")
            h.night -> listOf(what, if ((i until minOf(COUNT, i + 6)).all { hours.air(it.toDouble()).weather == weather }) "all night" else "for now")
            h.wind <= 6 -> listOf(what, "and little wind")
            else -> listOf(what, "and ${h.wind} mph wind")
        }
        // The turn of the temperature that comes next.
        var end = i
        var way = 0
        for (q in i + 1 until minOf(COUNT, i + 16)) {
            val v = (all[q].temperature - all[q - 1].temperature).sign
            if (v == 0) continue
            if (way == 0) way = v
            if (v != way) break
            end = q
        }
        val line = when {
            weather == Weather.Fog && h.air.fog > .2 -> "You see ${if (h.air.fog > .6) "a quarter mile" else if (h.air.fog > .4) "half a mile" else "1 mile"}."
            end > i && abs(all[end].temperature - h.temperature) > 1 -> "${if (way > 0) "Up" else "Down"} to ${all[end].temperature}° by ${clock(all[end].clock)}."
            else -> "Wind ${h.wind} mph."
        }
        // What the city says itself goes first.
        val own = numbers.words[i]
        return Said(own?.headline ?: headline, own?.line ?: line)
    }

    private fun now(weather: Weather, night: Boolean) = when (weather) {
        Weather.Clear -> if (night) "Clear" else "Sunny"
        Weather.Few -> "Some cloud"
        Weather.Overcast -> "Grey sky"
        Weather.Snowy -> "Snow on the ground"
        Weather.Wind -> "Strong wind"
        Weather.Heat -> if (night) "A hot night" else "Very hot"
        else -> weather.name
    }

    private fun coming(weather: Weather, night: Boolean) = when (weather) {
        Weather.Clear -> if (night) "clear" else "sun"
        Weather.Few -> "some cloud"
        Weather.Overcast -> "grey"
        Weather.Snowy -> "clear"
        else -> weather.name.lowercase()
    }

    companion object {
        const val COUNT = 48
        /** Of a chosen weather. */
        const val AMOUNT = .7
        private const val DAY = 0
        private val DAYS = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        private val STRONG = setOf(Weather.Fog, Weather.Drizzle, Weather.Rain, Weather.Thunder, Weather.Snow, Weather.Ice, Weather.Smoke, Weather.Heat, Weather.Wind)

        fun clock(hour: Int): String = "${if (hour % 12 == 0) 12 else hour % 12} ${if (hour < 12) "AM" else "PM"}"
    }
}
