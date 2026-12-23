package zone.disinfo.wx.ui

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONObject
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.data.TemperatureUnit
import zone.disinfo.wx.data.WindUnit

/** The server sends F, mph and inches; [field] is its short name for the weather field. */
internal fun radarFieldValue(field: String?, value: Double, units: DisplayUnits): Double =
    when (field) {
        "tmp", "dpt" -> units.toTemp(value)
        "wind", "gust" -> units.toWind(value)
        "qpf" -> if (units.precipitationUnit == PrecipitationUnit.MM) value * 25.4 else value
        "snowtot" -> if (units.precipitationUnit == PrecipitationUnit.MM) value * 2.54 else value
        else -> value
    }

/** Unit text for a converted field. A unit the person kept stays exactly as the server wrote it. */
internal fun radarFieldUnit(field: String?, native: String, units: DisplayUnits): String =
    when (field) {
        "tmp", "dpt" -> if (units.temperatureUnit == TemperatureUnit.C) "°C" else native
        "wind", "gust" -> if (units.windUnit == WindUnit.MPH) native else units.windLabel
        "qpf" -> if (units.precipitationUnit == PrecipitationUnit.MM) "mm" else native
        "snowtot" -> if (units.precipitationUnit == PrecipitationUnit.MM) "cm" else native
        else -> native
    }

/** Label for a legend value. The server's own numbers print exactly; converted ones are rounded. */
internal fun radarLegendTick(field: String?, value: Double, units: DisplayUnits): String {
    val shown = radarFieldValue(field, value, units)
    val digits = if (abs(shown) < 1) 2 else if (abs(shown) < 10) 1 else 0
    val text =
        if (shown == value) shown.toString() else String.format(Locale.US, "%.${digits}f", shown)
    val short = if ('.' in text) text.trimEnd('0').trimEnd('.') else text
    return when {
        short == "-0" -> "0"
        short.startsWith("0.") -> short.drop(1)
        else -> short
    }
}

/** Rate ticks are stored in inches an hour, where the colors sit on the scale. */
internal fun radarRateTicks(
    ticks: List<Pair<Float, Double>>,
    units: DisplayUnits,
): List<Pair<Float, String>> =
    ticks.map { (at, inches) -> at to radarLegendTick("qpf", inches, units) }

internal fun radarRateUnit(units: DisplayUnits): String =
    if (units.precipitationUnit == PrecipitationUnit.MM) "mm/hr" else "in/hr"

/** Longest round distance that fits in [meters], as its label and its length in meters. */
internal fun radarDistance(meters: Double, units: DisplayUnits): Pair<String, Double> {
    fun fit(steps: List<Int>, unit: String, size: Double): Pair<String, Double> {
        val step = steps.lastOrNull { it * size <= meters } ?: steps.first()
        return "$step $unit" to step * size
    }
    val long = listOf(1, 2, 5, 10, 20, 50, 100, 200)
    val short = listOf(50, 100, 200, 500, 1000, 2000, 5000)
    // There is no distance setting; someone reading wind in km/h reads distance in km.
    return if (units.windUnit == WindUnit.KMH)
        if (meters < 1000) fit(short.take(4), "m", 1.0) else fit(long + 500, "km", 1000.0)
    else if (meters < 1609.344) fit(short, "ft", .3048)
    else fit(long, "mi", 1609.344)
}

private val compassPoints =
    listOf(
        "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
        "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW",
    )

/** Lines for a tapped point. The popup prints the first large and the last small. */
internal fun radarPointLines(
    json: JSONObject,
    frame: RadarFrame,
    zone: String,
    units: DisplayUnits,
): List<String> = buildList {
    fun degrees(key: String) = units.toTemp(json.optDouble(key)).roundToInt()
    if (json.length() == 0) add("Outside the model area")
    if (json.has("tmp"))
        add(
            "${degrees("tmp")}°${units.temperatureUnit.code}" +
                if (json.has("dpt")) "  dew point ${degrees("dpt")}°" else ""
        )
    json.optJSONObject("wind")?.let { wind ->
        val mph = wind.optDouble("mph")
        val compass = compassPoints[(wind.optDouble("from") / 22.5).roundToInt().mod(16)]
        val gust = json.optDouble("gust", 0.0)
        add(
            if (mph < 1) "Wind calm"
            else
                "Wind $compass ${units.toWind(mph).roundToInt()} ${units.windLabel}" +
                    if (gust > mph + 3) ", gusts ${units.toWind(gust).roundToInt()}" else ""
        )
    }
    if (json.has("cloud")) add("Clouds ${json.optDouble("cloud").roundToInt()}%")
    json.optJSONObject("refc")
        ?.takeIf { it.optDouble("dbz") >= 10 }
        ?.let {
            add(
                "Radar ${it.optDouble("dbz").roundToInt()} dBZ " +
                    "${if (it.optBoolean("snow")) "snow" else "rain"} (simulated)"
            )
        }
    val liquid = json.optDouble("qpf", 0.0)
    if (liquid >= .01) add("Precip ${units.precip(liquid)} since run start")
    val snow = json.optDouble("snowtot", 0.0)
    if (snow >= .1) add("Snow ${units.precip(snow, snow = true)} since run start")
    add(
        "${radarClock(frame.time, zone, units, weekday = true)} · " +
            if (frame.observed) "observed (RTMA)" else "forecast (RRFS ${frame.cycle}Z run)"
    )
}
