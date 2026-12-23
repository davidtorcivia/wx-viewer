package zone.disinfo.wx.ui

import java.time.Instant
import java.time.ZoneId
import kotlin.math.*
import zone.disinfo.wx.data.*

/** Plain answers drawn from the same rows the charts plot. Each is null when the data cannot say. */

private const val YESTERDAY = 24 * WX_HOUR
private const val MATCH_WINDOW = 45 * 60_000L

internal data class YesterdayComparison(val differenceF: Double, val station: String)

/**
 * Compares the station with itself. The hero's analysis and a station some miles away would mix a
 * real change with a standing difference between the two.
 */
internal fun comparedWithYesterday(history: WeatherHistory?, now: Long): YesterdayComparison? {
    history ?: return null
    val rows = history.hours.filter { it.tempF?.isFinite() == true }
    val latest =
        rows
            .filter { it.timeMillis <= now }
            .maxByOrNull { it.timeMillis }
            ?.takeIf { now - it.timeMillis <= 90 * 60_000L } ?: return null
    val target = latest.timeMillis - YESTERDAY
    val earlier =
        rows
            .minByOrNull { abs(it.timeMillis - target) }
            ?.takeIf { abs(it.timeMillis - target) <= MATCH_WINDOW } ?: return null
    val difference = (latest.tempF ?: return null) - (earlier.tempF ?: return null)
    return YesterdayComparison(difference, history.stationName)
}

internal fun YesterdayComparison.sentence(units: DisplayUnits): String {
    val shown = units.toTempDelta(differenceF).roundToInt()
    return when {
        shown == 0 -> "Same as this time yesterday"
        shown > 0 -> "$shown° warmer than this time yesterday"
        else -> "${-shown}° colder than this time yesterday"
    }
}

internal data class OutsideWindow(val start: Long, val end: Long)

private const val BEST_GUST = 20.0
private val BEST_FEEL = 50.0..82.0

/** The rules, for anyone who asks why. Kept beside the code that applies them. */
internal fun outsideRules(units: DisplayUnits): String =
    "Daylight, dry, gusts under ${wind(BEST_GUST, units)}, and feels like " +
        "${degrees(BEST_FEEL.start, units)} to ${degrees(BEST_FEEL.endInclusive, units)}."

/** Longest comfortable daylight run of at least two hours, before the end of tomorrow. */
internal fun bestOutsideWindow(forecast: Forecast, place: Place, now: Long): OutsideWindow? {
    if (forecast.hourlyStepMillis > WX_HOUR) return null
    val zone = runCatching { ZoneId.of(forecast.timeZone) }.getOrDefault(ZoneId.of("UTC"))
    val end =
        Instant.ofEpochMilli(now)
            .atZone(zone)
            .toLocalDate()
            .plusDays(2)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
    fun pleasant(row: WeatherHour): Boolean {
        val feels = feelsLike(row.tempF, row.dewpointF, row.windMph) ?: return false
        // An unreported gust or amount is unknown, not calm or dry.
        val gust = row.gustMph ?: return false
        if (row.precipIn == null && row.reflectivityDbz == null) return false
        return feels in BEST_FEEL &&
            gust < BEST_GUST &&
            !wetHour(row) &&
            webSunAltitude(row.timeMillis, place.lat, place.lon) > 0 &&
            webSunAltitude(row.timeMillis + WX_HOUR, place.lat, place.lon) > -1
    }
    val runs = mutableListOf<MutableList<WeatherHour>>()
    for (row in forecast.hours.sortedBy { it.timeMillis }) {
        if (row.timeMillis + WX_HOUR <= now || row.timeMillis >= end || !pleasant(row)) continue
        val run = runs.lastOrNull()
        if (run != null && row.timeMillis - run.last().timeMillis == WX_HOUR) run += row
        else runs += mutableListOf(row)
    }
    val today = weatherDate(now, forecast.timeZone)
    val usable = runs.filter { it.size >= 2 }
    // Today first: a nicer tomorrow does not help with this afternoon.
    val best =
        usable
            .filter { weatherDate(it.first().timeMillis, forecast.timeZone) == today }
            .ifEmpty { usable }
            .maxByOrNull { it.size } ?: return null
    return OutsideWindow(max(best.first().timeMillis, now), best.last().timeMillis + WX_HOUR)
}

/** Null when it is already at or below freezing: that is current weather, not news. */
internal fun nextFreeze(forecast: Forecast, currentF: Double?, now: Long): Long? {
    if (currentF == null || currentF <= 32) return null
    return forecast.hours
        .filter { it.timeMillis > now && it.timeMillis <= now + 36 * WX_HOUR }
        .sortedBy { it.timeMillis }
        .firstOrNull { row -> row.tempF?.let { it <= 32 } == true }
        ?.timeMillis
}

internal data class HeroInsight(val text: String, val detail: String? = null)

/** At most two lines, most consequential first. */
internal fun heroInsights(
    forecast: Forecast,
    history: WeatherHistory?,
    place: Place,
    units: DisplayUnits,
    now: Long,
): List<HeroInsight> {
    val zone = forecast.timeZone
    val today = weatherDate(now, zone)
    fun day(time: Long): String =
        when (weatherDate(time, zone)) {
            today -> ""
            today.plusDays(1) -> " tomorrow"
            else -> " " + clock(time, zone, "EEEE")
        }
    val result = mutableListOf<HeroInsight>()
    nextFreeze(forecast, observationRow(forecast, now)?.tempF, now)?.let {
        result += HeroInsight("Freezing by ${units.hourText(it, zone)}${day(it)}")
    }
    comparedWithYesterday(history, now)?.let {
        result += HeroInsight(it.sentence(units), "Measured at ${it.station}")
    }
    bestOutsideWindow(forecast, place, now)?.let {
        val from = if (it.start <= now) "now" else units.hourText(it.start, zone)
        val until = units.hourText(it.end, zone)
        result +=
            HeroInsight("Best time outside${day(it.start)}: $from to $until", outsideRules(units))
    }
    return result.take(2)
}
