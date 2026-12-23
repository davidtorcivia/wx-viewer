package zone.disinfo.wx.ui

import androidx.compose.ui.graphics.Color
import java.util.Locale
import kotlin.math.*
import zone.disinfo.wx.data.*

internal enum class PlumeParameter(
    val label: String,
    val title: String,
    val api: String,
    val mapLayer: String,
    val total: Boolean = false,
) {
    TEMPERATURE("Temperature", "Temperature", "3hrly-TMP", "temp"),
    PRECIPITATION("Precipitation", "Total Precipitation", "Total-QPF", "precip", true),
    WIND("Wind", "10m Wind Speed", "3h-10mWND", "wind"),
    SNOW("Snow", "Total Snowfall", "Total-SNO", "snow", true),
    PRECIPITATION_3H("Precipitation", "3-Hour Precipitation", "3hrly-QPF", "radar"),
    SNOW_3H("Snow", "3-Hour Snowfall", "3hrly-SNO", "snow");

    val snow
        get() = this == SNOW || this == SNOW_3H

    val precip
        get() = this == PRECIPITATION || this == PRECIPITATION_3H

    /** The server sends Fahrenheit, knots and inches. */
    fun convert(v: Double, units: DisplayUnits): Double =
        when {
            this == TEMPERATURE -> units.toTemp(v)
            this == WIND -> units.toWind(v * 1.150779)
            units.precipitationUnit != PrecipitationUnit.MM -> v
            snow -> v * 2.54
            else -> v * 25.4
        }

    fun unit(units: DisplayUnits): String =
        when {
            this == TEMPERATURE -> "°${units.temperatureUnit.code}"
            this == WIND -> units.windLabel
            units.precipitationUnit != PrecipitationUnit.MM -> "in"
            snow -> "cm"
            else -> "mm"
        }

    /** A converted value without its unit, except the degree sign. [largest] sets the precision. */
    private fun number(v: Double, units: DisplayUnits, largest: Double = v): String =
        when {
            this == TEMPERATURE -> "${v.roundToInt()}°"
            this == WIND -> v.roundToInt().toString()
            snow -> fixed(v, 1)
            units.precipitationUnit == PrecipitationUnit.MM -> fixed(v, if (largest < 9.95) 1 else 0)
            else -> fixed(v, 2)
        }

    fun text(v: Double, units: DisplayUnits): String =
        withUnit(number(convert(v, units), units), units)

    fun range(lo: Double, hi: Double, units: DisplayUnits): String =
        withUnit(span(lo, hi, units, " to "), units)

    /** [range] for a chart that already names its unit. */
    fun span(lo: Double, hi: Double, units: DisplayUnits, to: String = "–"): String {
        val a = number(convert(lo, units), units, convert(hi, units))
        val b = number(convert(hi, units), units)
        return if (a == b) b else a.removeSuffix("°") + to + b
    }

    private fun withUnit(number: String, units: DisplayUnits) =
        if (this == TEMPERATURE) number else "$number ${unit(units)}"
}

private fun fixed(v: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", v)

/** An earlier run's best estimate. [rank] 0 is the run just before the one on the chart. */
internal data class PriorPlume(val label: String, val points: List<EnsemblePoint>, val rank: Int)

internal data class PlumeBundle(val current: EnsembleData, val previous: List<PriorPlume>)

internal val EnsembleData.members: List<List<EnsemblePoint>>
    get() = series.filterKeys { it != "Mean" && it != "RRFS" }.values.toList()

/**
 * Earlier runs, comparable with [current]. A total counts from its own run's start, so an older
 * one is recounted from the current run's start, and left out if it does not reach that far.
 */
internal fun priorPlumes(
    current: EnsembleData,
    older: List<EnsembleData?>,
    total: Boolean,
): List<PriorPlume> =
    older
        .filterNotNull()
        .filter { it.cycle.epoch < current.cycle.epoch }
        .mapNotNull { run ->
            val start = current.cycle.epoch
            val points =
                if (!total) run.mean
                else {
                    val before = ensembleInterpolate(run.mean, start) ?: return@mapNotNull null
                    run.mean
                        .filter { it.timeMillis >= start }
                        .map { EnsemblePoint(it.timeMillis, (it.value - before).coerceAtLeast(0.0)) }
                }
            val rank = ((start - run.cycle.epoch) / (6 * ENSEMBLE_HOUR)).toInt() - 1
            PriorPlume("${run.cycle.run}Z", points, rank).takeIf { points.isNotEmpty() }
        }

/** The stations we treat as standing in for a place, matching the forecast page's plume card. */
internal const val PLUME_STATION_KM = 40.0

internal val ForecastStation.near
    get() = (km ?: Double.POSITIVE_INFINITY) <= PLUME_STATION_KM

internal fun plumeDistance(km: Double, units: DisplayUnits): String {
    val metric = units.precipitationUnit == PrecipitationUnit.MM
    val distance = if (metric) km else km / 1.609344
    val unit = if (metric) "km" else "mi"
    return if (distance < 1) "under 1 $unit" else "${distance.roundToInt()} $unit"
}

/** Whole steps of 1, 2 or 5 that cover [lo]..[hi] in at most [most] intervals. */
internal fun niceTicks(lo: Double, hi: Double, most: Int): List<Double> {
    var magnitude = 10.0.pow(floor(log10((hi - lo) / most)))
    while (true) {
        for (factor in listOf(1, 2, 5)) {
            val step = factor * magnitude
            val first = floor(lo / step + 1e-6).toLong()
            val last = ceil(hi / step - 1e-6).toLong()
            if (last - first <= most) return (first..last).map { it * step }
        }
        magnitude *= 10
    }
}

/** Axis labels share the decimals their step needs, so 0.5, 1.0, 1.5 line up. */
internal fun tickLabels(ticks: List<Double>, p: PlumeParameter, units: DisplayUnits): List<String> {
    val step = ticks[1] - ticks[0]
    val digits = if (step > .999) 0 else if (step > .0999) 1 else 2
    return ticks.mapIndexed { i, tick ->
        fixed(tick, digits) +
            when {
                p == PlumeParameter.TEMPERATURE -> "°"
                i == ticks.lastIndex -> " ${p.unit(units)}"
                else -> ""
            }
    }
}

/** "3 PM" today, "Thu 3 PM" on another day at the place, kept on one line by no-break spaces. */
internal fun plumeHour(time: Long, now: Long, units: DisplayUnits, zone: String): String {
    val day = plumeTime(time, zone, "EEE d")
    val hour = units.hourText(time, zone)
    val text =
        if (day == plumeTime(now, zone, "EEE d")) hour else "${day.substringBefore(' ')} $hour"
    return text.replace(' ', '\u00A0')
}

/**
 * How far the ensemble's likely range (10th to 90th percentile) spreads in the hours ahead, or
 * null without one. Agreement has to hold for every hour ahead; disagreement names its widest hour.
 */
internal fun plumeVerdict(
    data: EnsembleData,
    p: PlumeParameter,
    units: DisplayUnits,
    zone: String,
    now: Long = System.currentTimeMillis(),
): String? {
    val ahead = data.mean.filter { it.timeMillis >= now && it.p10 != null && it.p90 != null }
    if (ahead.size < 2) return null
    fun spread(at: EnsemblePoint) = at.p90!! - at.p10!!
    fun hour(at: EnsemblePoint) = plumeHour(at.timeMillis, now, units, zone)
    if (p == PlumeParameter.TEMPERATURE || p == PlumeParameter.WIND) {
        val widest = ahead.maxBy(::spread)
        val agree = spread(widest) <= 6
        val at = if (agree) ahead.maxBy { it.value } else widest
        val lead = if (agree) "Runs agree" else if (spread(widest) >= 12) "Wide spread" else "Some spread"
        return "$lead: ${p.range(at.p10!!, at.p90!!, units)} at ${hour(at)}"
    }
    val at = if (p.total) ahead.last() else ahead.maxBy { it.p90!! }
    val lo = at.p10!!
    val hi = at.p90!!
    val trace = if (p.snow) .1 else .01
    val floor = if (p.snow) 1.0 else .1
    if (hi < trace)
        return "Runs agree: ${if (p.snow) "no snow" else "dry"} through ${hour(ahead.last())}"
    val whenText = if (p.total) "by ${hour(at)}" else "over 3 hours, to ${hour(at)}"
    val agree = hi - lo <= max(floor, at.value * .5)
    return when {
        agree && lo < trace -> "Runs agree: ${p.text(hi, units)} at most"
        agree -> "Runs agree: ${p.range(lo, hi, units)}"
        hi - lo > max(floor * 3, at.value * .75) -> "Wide spread: ${p.range(lo, hi, units)}"
        else -> "Some spread: ${p.range(lo, hi, units)}"
    } + " $whenText"
}

/** The best estimate's own extremes ahead. Totals only grow, so their verdict already says it. */
internal fun plumePeaks(
    data: EnsembleData,
    p: PlumeParameter,
    units: DisplayUnits,
    zone: String,
    now: Long = System.currentTimeMillis(),
): String? {
    val ahead = data.mean.filter { it.timeMillis >= now }
    if (p.total || ahead.size < 2) return null
    fun say(at: EnsemblePoint) =
        "${p.text(at.value, units)} at ${plumeHour(at.timeMillis, now, units, zone)}"
    val high = ahead.maxBy { it.value }
    return when (p) {
        PlumeParameter.TEMPERATURE -> "High ${say(high)}, low ${say(ahead.minBy { it.value })}."
        PlumeParameter.WIND -> "Strongest ${say(high)}."
        else -> if (high.value < .01) null else "Heaviest 3 hours: ${p.text(high.value, units)} to ${plumeHour(high.timeMillis, now, units, zone)}."
    }
}

internal fun plumeTrend(
    bundle: PlumeBundle,
    p: PlumeParameter,
    units: DisplayUnits,
    now: Long = System.currentTimeMillis(),
): String {
    val prev = bundle.previous.firstOrNull { it.rank == 0 } ?: return ""
    val shared =
        bundle.current.mean
            .filter { it.timeMillis >= now }
            .mapNotNull { at ->
                ensembleInterpolate(prev.points, at.timeMillis)?.let { at.value - it }
            }
    if (shared.isEmpty()) return ""
    val diff = if (p.total) shared.last() else shared.average()
    val flat =
        when (p) {
            PlumeParameter.TEMPERATURE -> 2.0
            PlumeParameter.WIND -> 2.0
            PlumeParameter.SNOW -> .3
            else -> .05
        }
    if (abs(diff) < flat) return "Little change from the ${prev.label} run"
    val words =
        when {
            p == PlumeParameter.TEMPERATURE -> "Warmer" to "Cooler"
            p == PlumeParameter.WIND -> "Windier" to "Calmer"
            p.snow -> "Snowier" to "Less snowy"
            else -> "Wetter" to "Drier"
        }
    val amount =
        if (p == PlumeParameter.TEMPERATURE) "${units.tempDelta(abs(diff)).roundToInt()}°"
        else p.text(abs(diff), units)
    return "${if (diff > 0) words.first else words.second} than the ${prev.label} run by\u00A0$amount"
}

/** What falls by the end of the run, snow first: a lead phrase, then the amount. */
internal fun plumeHeadline(
    snow: EnsembleData?,
    rain: EnsembleData?,
    units: DisplayUnits,
    zone: String,
    now: Long = System.currentTimeMillis(),
): Pair<String, String>? {
    fun about(data: EnsembleData?, p: PlumeParameter, least: Double, trace: Double): Pair<String, String>? {
        val stats = data?.statistics(false)?.takeIf { it.high > least } ?: return null
        val by = plumeHour(data.mean.last().timeMillis, now, units, zone)
        val name = if (p.snow) "Snow" else "Rain"
        return if (stats.low >= trace)
            "$name likely:" to " about ${p.text(stats.mean ?: stats.high, units)} by $by"
        else "$name possible:" to " up to ${p.text(stats.high, units)} by $by"
    }
    return about(snow, PlumeParameter.SNOW, .5, .1)
        ?: about(rain, PlumeParameter.PRECIPITATION, .1, .01)
        ?: rain?.mean?.lastOrNull()?.let {
            "Little or no rain or snow" to " by ${plumeHour(it.timeMillis, now, units, zone)}"
        }
}

/** "Rain from Wed 1 AM, then snow from Wed 7 AM", from spells of at least two reports. */
internal fun precipitationTypeText(
    hours: List<PrecipTypeHour>,
    units: DisplayUnits,
    zone: String,
    now: Long = System.currentTimeMillis(),
): String {
    val spells = mutableListOf<Pair<PrecipTypeHour, Int>>()
    hours.forEach { hour ->
        val last = spells.lastOrNull()
        if (last != null && last.first.kind == hour.kind)
            spells[spells.lastIndex] = last.first to last.second + 1
        else spells += hour to 1
    }
    val changes = mutableListOf<PrecipTypeHour>()
    for ((start, count) in spells)
        if (start.kind != null && count >= 2 && changes.lastOrNull()?.kind != start.kind)
            changes += start
    if (changes.isEmpty()) return "Brief or mixed precipitation"
    return changes
        .take(3)
        .joinToString(", then ") {
            "${precipitationTypeName(it.kind!!)} from ${plumeHour(it.timeMillis, now, units, zone)}"
        }
        .replaceFirstChar(Char::uppercase)
}

internal fun precipitationTypeName(kind: String) =
    when (kind) {
        "snow" -> "snow"
        "rain" -> "rain"
        "zr" -> "freezing rain"
        else -> "sleet"
    }

/** [hidden] holds the [PlumeLine.key]s switched off. */
internal data class PlumePlotStyle(val mode: String = "bands", val hidden: Set<String> = emptySet())

/** One line on a plume chart. The chart, its legend and the saved image all draw from this list. */
internal class PlumeLine(
    val key: String,
    val label: String,
    val color: Color,
    val width: Float,
    val dash: FloatArray? = null,
    val series: List<List<EnsemblePoint>>,
)

internal fun plumeColor(p: PlumeParameter, colors: WxColors): Color =
    when {
        p.snow -> colors.snow
        p.precip -> colors.rain
        p == PlumeParameter.WIND -> colors.wind
        else -> colors.ink
    }

internal fun plumeLines(
    data: EnsembleData,
    p: PlumeParameter,
    previous: List<PriorPlume>,
    mode: String,
    colors: WxColors,
): List<PlumeLine> = buildList {
    val accent = plumeColor(p, colors)
    add(PlumeLine("Mean", "Estimate", accent, 3.5f, null, listOf(data.mean)))
    if (data.rrfs.isNotEmpty())
        add(PlumeLine("RRFS", "RRFS", accent, 1.5f, floatArrayOf(5f, 4f), listOf(data.rrfs)))
    if (mode != "bands" && data.members.isNotEmpty())
        add(PlumeLine("MEM", "Members", accent.copy(alpha = .45f), 1f, null, data.members))
    previous.forEach {
        add(
            PlumeLine(
                "run${it.rank}",
                it.label,
                if (it.rank == 0) colors.inkSoft else colors.edge,
                if (it.rank == 0) 1.5f else 1.25f,
                if (it.rank > 1) floatArrayOf(1.5f, 3.5f) else null,
                listOf(it.points),
            )
        )
    }
}
