package zone.disinfo.wx.ui.city

import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.WeatherDay

/** The headline and the small line of every stop, by rule, in the manner of the cities of the web page. */
internal class PageWords(private val hours: List<StoryHour>, private val units: DisplayUnits, private val zone: ZoneId) {
    class Said(val headline: List<String>, val line: String?)

    fun clock(time: Long): String = if (time % 3_600_000 == 0L) units.hourText(time, zone.id) else units.timeOf(time, zone.id)

    private fun temperature(i: Int) = hours[i].told?.tempF?.let { units.toTemp(it).roundToInt() }

    fun hour(i: Int): Said {
        val h = hours[i]
        if (h.told == null) return Said(emptyList(), null)
        val what = now(h.sky.weather, h.night)
        val j = (i + 1 until hours.size).firstOrNull { hours[it].told != null && hours[it].sky.weather != h.sky.weather }
        val headline = when {
            j != null && h.sky.weather in STRONG -> listOf(what, "until ${clock(hours[j].time)}")
            j != null && (j - i <= 6 || j - i <= 14 && hours[j].sky.weather in STRONG) -> listOf("$what,", "${coming(hours[j].sky.weather, hours[j].night)} from ${clock(hours[j].time)}")
            h.night -> listOf(what, "all night")
            h.told.windMph == null -> listOf(what)
            h.told.windMph <= 6 -> listOf(what, "and little wind")
            else -> listOf(what, "and ${wind(h.told.windMph)} wind")
        }
        return Said(headline, turn(i) ?: h.told.windMph?.let { "Wind ${wind(it)}." })
    }

    /** The turn of the temperature that comes next. */
    private fun turn(i: Int): String? {
        val here = temperature(i) ?: return null
        var end = i
        var way = 0
        for (q in i + 1 until minOf(hours.size, i + 16)) {
            val v = ((temperature(q) ?: break) - (temperature(q - 1) ?: break)).sign
            if (v == 0) continue
            if (way == 0) way = v
            if (v != way) break
            end = q
        }
        val there = temperature(end) ?: return null
        return if (abs(there - here) > 1) "${if (way > 0) "Up" else "Down"} to $there° by ${clock(hours[end].time)}." else null
    }

    fun day(d: WeatherDay): Said {
        val weather = SkyRule.day(d).weather
        val chance = d.pop?.roundToInt()
        return when {
            weather == Weather.Rain || weather == Weather.Snow -> Said(listOf("${weather.name},", "$chance%"), null)
            weather == Weather.Wind -> Said(listOf("Strong wind"), d.windMph?.let { "Wind ${wind(it)}." })
            d.cloud == null -> Said(emptyList(), null)
            weather == Weather.Clear -> Said(listOf("Sun", "all day"), null)
            weather == Weather.Overcast -> Said(listOf("Grey", "all day"), null)
            else -> Said(listOf("Sun and", "some cloud"), null)
        }
    }

    private fun wind(mph: Double) = "${units.toWind(mph).roundToInt()} ${units.windLabel}"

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
        Weather.Few -> "cloud"
        Weather.Overcast -> "grey"
        Weather.Snowy -> "clear"
        else -> weather.name.lowercase()
    }

    private companion object {
        val STRONG = setOf(Weather.Fog, Weather.Drizzle, Weather.Rain, Weather.Thunder, Weather.Snow, Weather.Ice, Weather.Smoke, Weather.Heat, Weather.Wind)
    }
}
