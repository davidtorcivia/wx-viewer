package zone.disinfo.wx.ui

import java.util.Locale
import kotlin.math.*
import zone.disinfo.wx.data.*

/** `precipIn` is always liquid water; `snowIn` is depth on the ground. They are never added. */
private fun wetAmount(row: WeatherHour) = row.precipIn?.takeIf { it >= .01 }

private fun snowHour(row: WeatherHour) = wetAmount(row) != null && row.snowy == true

/** Water fell near or below freezing and the source names no type, as station gauges never do. */
internal fun untypedPrecip(row: WeatherHour) =
    wetAmount(row) != null && row.snowy == null && row.tempF != null && row.tempF <= 34

/** An hour's amount: snow as depth when the forecast gives one, otherwise as water. */
internal fun hourPrecipAmount(row: WeatherHour, units: DisplayUnits): String {
    val water = row.precipIn ?: return "--"
    return if (water < .01) "Dry"
    else if (row.snowy == true && row.snowIn != null) units.precip(row.snowIn, snow = true)
    else units.precip(water)
}

internal fun hourPrecipKind(row: WeatherHour): String? =
    when {
        wetAmount(row) == null -> null
        row.snowy != true -> "Rain"
        row.snowIn != null -> "Snow"
        else -> "Melted snow"
    }

internal fun hourPrecip(row: WeatherHour, units: DisplayUnits): String =
    listOfNotNull(hourPrecipAmount(row, units), hourPrecipKind(row)?.lowercase()).joinToString(" ")

/** What the precipitation lane plots. One unit for the whole lane, so mixed hours share water. */
internal data class PrecipLane(
    val hasRain: Boolean,
    val hasSnow: Boolean,
    val known: Boolean,
    val depth: Boolean,
    val top: Double,
    private val metric: Boolean,
) {
    val unit: String
        get() = if (!metric) "inches" else if (depth) "cm" else "mm"

    /** An axis label for an amount in [unit]. */
    fun label(amount: Double): String =
        when {
            unit != "inches" -> String.format(Locale.US, "%.1f %s", amount, unit)
            depth -> String.format(Locale.US, "%.1f\"", amount)
            else -> String.format(Locale.US, "%.2f\"", amount)
        }

    /** Amount in [unit], or null when the hour is dry or unknown. */
    fun amount(row: WeatherHour): Double? =
        wetAmount(row)?.let {
            if (depth) row.snowIn!! * (if (metric) 2.54 else 1.0)
            else it * (if (metric) 25.4 else 1.0)
        }
}

internal fun precipLane(rows: List<WeatherHour>, units: DisplayUnits): PrecipLane {
    val wet = rows.filter { wetAmount(it) != null }
    val lane =
        PrecipLane(
            hasRain = wet.any { !snowHour(it) },
            hasSnow = wet.any(::snowHour),
            known = rows.any { it.precipIn != null },
            depth = wet.isNotEmpty() && wet.all { snowHour(it) && it.snowIn != null },
            top = 0.0,
            metric = units.precipitationUnit == PrecipitationUnit.MM,
        )
    return lane.copy(top = laneTop(wet.maxOfOrNull { lane.amount(it)!! } ?: 0.0, lane.unit))
}

/** The first round number at or above [peak], and never so small that a trace fills the lane. */
private fun laneTop(peak: Double, unit: String): Double {
    var tenths = if (unit == "mm") 10 else 1
    while (true) {
        for (step in listOf(1, 2, 3, 5))
            if (peak <= step * tenths / 10.0 + 1e-9) return step * tenths / 10.0
        tenths *= 10
    }
}

/** One line of the dial's centre: the past 24 hours, what it is, the next 24. */
internal data class DialReading(val label: String, val past: String, val next: String)

/**
 * Station gauges report melted water with no type, so a past snow depth is never shown. Once snow
 * is involved on either side the shared line counts water and is called "precip", not "rain".
 */
internal fun dialReadings(
    past: List<WeatherHour>,
    next: List<WeatherHour>,
    units: DisplayUnits,
): List<DialReading> {
    fun water(rows: List<WeatherHour>) =
        rows.mapNotNull { it.precipIn }.takeIf { it.isNotEmpty() }?.sum().let {
            if (it == null) "—" else if (it < .005) "Dry" else units.precip(it)
        }
    fun temp(value: Double?) = value?.let { degrees(it, units) } ?: "—"
    val snow = next.filter(::snowHour)
    return buildList {
        if (snow.isNotEmpty()) {
            val depths = snow.mapNotNull { it.snowIn }
            add(
                DialReading(
                    "snow",
                    "—",
                    if (depths.size == snow.size) units.precip(depths.sum(), snow = true) else "—",
                )
            )
        }
        add(
            DialReading(
                if (snow.isNotEmpty() || past.any(::untypedPrecip)) "precip" else "rain",
                water(past),
                water(next),
            )
        )
        val before = past.mapNotNull { it.tempF }
        val after = next.mapNotNull { it.tempF }
        add(DialReading("low", temp(before.minOrNull()), temp(after.minOrNull())))
        add(DialReading("high", temp(before.maxOrNull()), temp(after.maxOrNull())))
    }
}

/** Dark hours between two times, clipped to them. */
internal fun nightSpans(from: Long, to: Long, place: Place): List<LongRange> {
    val step = 10 * 60_000L
    val spans = mutableListOf<LongRange>()
    var start: Long? = null
    var at = from
    while (at < to) {
        if (webSunAltitude(at, place.lat, place.lon) < -.8) start = start ?: at
        else {
            start?.let { spans += it..at }
            start = null
        }
        at += step
    }
    start?.let { spans += it..to }
    return spans
}

/**
 * Whether a [width] by [height] box centred at ([dx], [dy]) from the dial's centre clears the
 * inside edge of the band, all in dial units. The band winds outward, so each corner differs.
 */
internal fun fitsDial(width: Double, height: Double, dx: Double, dy: Double): Boolean =
    listOf(-1, 1).all { sx ->
        listOf(-1, 1).all { sy ->
            val x = dx + sx * width / 2
            val y = dy + sy * height / 2
            val turn = ((atan2(y, x) + PI / 2) / (2 * PI) + 1) % 1
            hypot(x, y) <= dialInnerEdge(24 * turn)
        }
    }
