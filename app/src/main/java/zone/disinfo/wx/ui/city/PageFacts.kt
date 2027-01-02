package zone.disinfo.wx.ui.city

import kotlin.math.abs
import kotlin.math.roundToInt
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.AirReport
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.WeatherDay
import zone.disinfo.wx.ui.PrecipPeriod
import zone.disinfo.wx.ui.feelsLike
import zone.disinfo.wx.ui.wetHour

/** The lines of Details. What the forecast does not tell has no line, and snow has one only where snow is told. */
internal object PageFacts {
    /** [chance] is that of the half day in which the hour lies, and what that is called: "today", "Friday night"; [next] the weather that comes after this one, and when; [sun] the next sunrise or sunset. */
    fun hour(
        h: StoryHour,
        chance: Pair<PrecipPeriod, String>?,
        next: Pair<StoryHour, String>?,
        sun: Pair<SunTurn, String>?,
        units: DisplayUnits,
        air: AirReport? = null,
        showAir: Boolean = false,
    ): List<PageFact> {
        val t = h.told ?: return emptyList()
        val falls = wetHour(t)
        val snows = h.sky.weather == Weather.Snow
        val feels = feelsLike(t.tempF, t.dewpointF, t.windMph)?.takeIf { abs(it - t.tempF!!) >= 3 }
        val spread = t.tempSpread?.takeIf { it.p10 != null && it.p90 != null && it.p90 - it.p10 >= 6.0 }?.let {
            val lo = units.toTemp(it.p10!!).roundToInt()
            val hi = units.toTemp(it.p90!!).roundToInt()
            PageFact("Model spread", "${lo}° to ${hi}°", link = "Plumes")
        }
        val airFact = if (showAir) air?.air?.let { a ->
            PageFact("Air quality", "AQI ${a.aqi}, ${aqiLabel(a.aqi)}")
        } else null
        val pollenFact = if (showAir) air?.pollen?.firstOrNull()?.let(::pollenLine)?.let {
            PageFact("Pollen", it)
        } else null
        return listOfNotNull(
            feels?.let { PageFact("Feels like", "${units.toTemp(it).roundToInt()}°") },
            t.windMph?.let { PageFact("Wind", "${wind(it, units)}${t.gustMph?.takeIf { g -> g > it }?.let { g -> ", gusts ${units.toWind(g).roundToInt()}" }.orEmpty()}") },
            t.precipIn?.takeIf { falls && it >= .01 && !snows }?.let { PageFact("How hard", "${units.precip(it).inches()} in the hour") },
            t.snowIn?.takeIf { falls && it >= .1 && snows }?.let { PageFact("Snow this hour", units.precip(it, snow = true).inches()) },
            // While it falls nobody asks how likely it is.
            chance?.takeIf { !falls }?.let { (of, whenIt) -> of.chance?.let { PageFact(if (of.kind.isSnow) "Chance of snow" else "Chance of rain", "${it.roundToInt()}% $whenIt") } },
            t.thunder?.takeIf { it >= 15 }?.let { PageFact("Chance of thunder", "${it.roundToInt()}%") },
            t.cloud?.let { PageFact("Sky", if (h.sky.weather == Weather.Fog) "Fog" else if (h.sky.weather == Weather.Smoke) "Smoky" else if (it < 12 && h.sky.weather == Weather.Clear || it < 1) "Clear" else "${it.roundToInt()}% cloud") },
            spread,
            airFact,
            pollenFact,
            next?.let { (then, at) -> PageFact("Next", "${name(then)}, $at") },
            // Keep Sunrise/Sunset last so dry-spell daylight checks remain invariant.
            sun?.let { (turn, at) -> PageFact(if (turn.rises) "Sunrise" else "Sunset", at) },
        )
    }

    fun day(d: WeatherDay, says: String?, tonight: PrecipPeriod?, units: DisplayUnits): List<PageFact> {
        val snow = SkyRule.snow(d)
        val spread = d.highRange?.takeIf { it.high - it.low >= 6.0 }?.let {
            val lo = units.toTemp(it.low).roundToInt()
            val hi = units.toTemp(it.high).roundToInt()
            PageFact("Model spread", "${lo}° to ${hi}°", link = "Plumes")
        }
        return listOfNotNull(
            if (d.lowF != null && d.highF != null) PageFact("Temperature", "${units.toTemp(d.lowF).roundToInt()}° to ${units.toTemp(d.highF).roundToInt()}°") else null,
            says?.let { PageFact("Sky", it.replace(CHANCE, "")) },
            listOfNotNull(d.pop?.let { "${it.roundToInt()}%" }, tonight?.chance?.let { "at night ${it.roundToInt()}%" }).joinToString(", ").ifEmpty { null }
                ?.let { PageFact(if (snow) "Chance of snow" else "Chance of rain", it) },
            // Of a day that is most likely dry no amount is told: a hundredth here and there is the mean of many forecasts.
            d.precipIn?.takeIf { (d.pop ?: 0.0) >= 30 && it >= .01 && !snow }?.let { PageFact("Rain that day", units.precip(it).inches()) },
            d.snowIn?.takeIf { (d.pop ?: 0.0) >= 30 && it >= .1 }?.let { PageFact("Snow that day", units.precip(it, snow = true).inches()) },
            d.thunder?.takeIf { it >= 15 }?.let { PageFact("Chance of thunder", "${it.roundToInt()}%") },
            d.windMph?.let { PageFact("Wind", "${wind(it, units)}${d.gustMph?.takeIf { g -> g > it }?.let { g -> ", gusts ${units.toWind(g).roundToInt()}" }.orEmpty()}") },
            spread,
        )
    }

    private fun aqiLabel(aqi: Int): String = when {
        aqi <= 50 -> "good"
        aqi <= 100 -> "moderate"
        aqi <= 150 -> "sensitive"
        aqi <= 200 -> "unhealthy"
        aqi <= 300 -> "very unhealthy"
        else -> "hazardous"
    }

    private fun pollenLine(day: zone.disinfo.wx.data.PollenDay): String? {
        fun word(v: Int?) = when {
            v == null || v < 2 -> null
            v >= 4 -> "high"
            v == 3 -> "mod"
            else -> "low"
        }
        val parts = listOfNotNull(
            word(day.tree)?.let { "Tree $it" },
            word(day.grass)?.let { "grass $it" },
            word(day.weed)?.let { "weed $it" },
        )
        return parts.take(2).joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { null }
    }

    private val CHANCE = Regex(", \\d+%$")

    private fun String.inches() = replace('"', '″')

    private fun wind(mph: Double, units: DisplayUnits) = "${units.toWind(mph).roundToInt()} ${units.windLabel}"

    private fun name(h: StoryHour): String = when (h.sky.weather) {
        Weather.Clear, Weather.Snowy -> "Clear sky"
        Weather.Few -> "Some cloud"
        Weather.Overcast -> "Gray sky"
        Weather.Thunder -> "Storms"
        Weather.Ice -> if (h.told?.text == "sleet") "Sleet" else "Freezing rain"
        Weather.Wind -> "Wind"
        Weather.Heat -> "Very hot"
        Weather.Smoke -> "Smoky"
        else -> h.sky.weather.name
    }
}
