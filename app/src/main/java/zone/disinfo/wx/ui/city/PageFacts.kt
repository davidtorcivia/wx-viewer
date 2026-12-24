package zone.disinfo.wx.ui.city

import kotlin.math.roundToInt
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.WeatherDay

/** The lines of Details. What the forecast does not tell has no line. */
internal object PageFacts {
    fun hour(h: StoryHour, units: DisplayUnits): List<PageFact> = h.told?.let { t ->
        listOfNotNull(
            t.windMph?.let { PageFact("Wind", "${wind(it, units)}${t.gustMph?.let { g -> ", gusts ${units.toWind(g).roundToInt()}" }.orEmpty()}") },
            t.precipIn?.takeIf { it >= .01 && t.snowy != true }?.let { PageFact("How hard", "${units.precip(it)} in the hour") },
            t.cloud?.let { PageFact("Sky", if (it < 12) "Clear" else "${it.roundToInt()}% cloud") },
        )
    }.orEmpty()

    fun day(d: WeatherDay, units: DisplayUnits): List<PageFact> = listOfNotNull(
        if (d.lowF != null && d.highF != null) PageFact("Temperature", "${units.toTemp(d.lowF).roundToInt()}° to ${units.toTemp(d.highF).roundToInt()}°") else null,
        d.pop?.let { PageFact("Chance of rain", "${it.roundToInt()}%") },
        d.windMph?.let { PageFact("Wind", wind(it, units)) },
    )

    private fun wind(mph: Double, units: DisplayUnits) = "${units.toWind(mph).roundToInt()} ${units.windLabel}"
}
