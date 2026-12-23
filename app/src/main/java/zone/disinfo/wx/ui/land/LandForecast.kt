package zone.disinfo.wx.ui.land

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import zone.disinfo.wx.data.*

private const val HOUR = 3_600_000L
/** Longer than any forecast; a corrupt date must not lay out years of paper. */
private const val DAYS_AHEAD = 16L
/** The history service answers with this many clock hours. */
private const val HOURS_BACK = 25

/** Where a value comes from. [Unknown] is the only honest answer where nobody measured or forecast. */
internal enum class LandSource {
    Station,
    Hourly,
    Daily,
    Unknown,
}

/** [value] is null exactly when [source] is [LandSource.Unknown]. */
internal data class LandValue(val value: Double?, val source: LandSource) {
    companion object {
        val Unknown = LandValue(null, LandSource.Unknown)

        fun of(value: Double?, source: LandSource) =
            if (value == null || !value.isFinite()) Unknown else LandValue(value, source)
    }
}

/** Amounts are for the whole of [start] up to [end]; the rest is for its beginning. */
internal data class LandHour(
    val start: Long,
    val end: Long,
    val tempF: LandValue = LandValue.Unknown,
    val dewpointF: LandValue = LandValue.Unknown,
    val windMph: LandValue = LandValue.Unknown,
    val gustMph: LandValue = LandValue.Unknown,
    val windFrom: LandValue = LandValue.Unknown,
    val cloud: LandValue = LandValue.Unknown,
    val precipIn: LandValue = LandValue.Unknown,
    val snowIn: LandValue = LandValue.Unknown,
    val reflectivityDbz: LandValue = LandValue.Unknown,
    /** Percent. */
    val thunder: LandValue = LandValue.Unknown,
    /** Whether what falls is snow; a station says so only in [text]. */
    val snowy: Boolean? = null,
    /** A station's own words. */
    val text: String? = null,
) {
    private val values
        get() =
            listOf(
                tempF, dewpointF, windMph, gustMph, windFrom, cloud, precipIn, snowIn, reflectivityDbz,
                thunder,
            )

    /** [LandSource.Unknown] for an hour nobody reported or forecast at all. */
    val source: LandSource
        get() =
            values.firstOrNull { it.source != LandSource.Unknown }?.source
                ?: if (text != null) LandSource.Station else LandSource.Unknown

    val known: Boolean
        get() = source != LandSource.Unknown
}

/** One local date, from midnight to midnight. Nothing here has a time of day. */
internal data class LandDay(
    val date: LocalDate,
    val start: Long,
    val end: Long,
    val highF: LandValue = LandValue.Unknown,
    val lowF: LandValue = LandValue.Unknown,
    val cloud: LandValue = LandValue.Unknown,
    val windMph: LandValue = LandValue.Unknown,
    val gustMph: LandValue = LandValue.Unknown,
    val precipIn: LandValue = LandValue.Unknown,
    val snowIn: LandValue = LandValue.Unknown,
    /** Percent, for the day itself. */
    val chance: LandValue = LandValue.Unknown,
    /** Percent, for the night that ends on this morning. */
    val nightChance: LandValue = LandValue.Unknown,
    val precipType: String? = null,
) {
    val known: Boolean
        get() =
            listOf(highF, lowF, cloud, windMph, gustMph, precipIn, snowIn, chance, nightChance).any {
                it.source != LandSource.Unknown
            }
}

/** The station that speaks for the hours before now. */
internal data class LandStation(val name: String, val distanceKm: Double?)

/**
 * All the sideways page may draw, and where each value comes from.
 *
 * [hours] has no holes: an hour that is missing stands there as unknown, because the land goes on
 * under it. It runs from the first reading to the last forecast hour, and before now it holds
 * readings only, never what a model once expected. [days] runs from today to the last day known.
 */
internal data class LandForecast(
    val origin: Long,
    val stepMillis: Long,
    val zone: ZoneId,
    val hours: List<LandHour>,
    val days: List<LandDay>,
    val station: LandStation?,
    /** The analysis of present conditions: neither a station nor a forecast, so it is kept apart. */
    val observation: Observation?,
    /** Hour by hour is still on its way, or the days are. */
    val hoursBuilding: Boolean,
    val daysBuilding: Boolean,
) {
    /** The end of what is known hour by hour, or [origin]. */
    val hourlyEnd: Long
        get() = hours.lastOrNull()?.end?.coerceAtLeast(origin) ?: origin

    /** Null where there is nothing to swipe through: only the present is known, or not even that. */
    val axis: LandAxis? by lazy {
        val end = maxOf(hourlyEnd, days.lastOrNull()?.end ?: origin)
        val start = hours.firstOrNull()?.start ?: origin
        if (end <= origin) null else LandAxis(origin, start, end, zone, hourlyEnd, stepMillis.coerceAtLeast(HOUR))
    }

    /** Only the station can speak for an hour that is over. */
    fun hasReading(time: Long): Boolean = hourAt(time)?.source == LandSource.Station

    fun hourAt(time: Long): LandHour? = hours.firstOrNull { time >= it.start && time < it.end }
}

/** Never throws on partial data and never fills a gap: what is not there is [LandSource.Unknown]. */
internal fun landForecast(
    forecast: Forecast?,
    history: WeatherHistory?,
    now: Long,
): LandForecast {
    val zone = runCatching { ZoneId.of(forecast?.timeZone ?: "UTC") }.getOrDefault(ZoneId.of("UTC"))
    val step = (forecast?.hourlyStepMillis ?: HOUR).coerceIn(60_000L, 24 * HOUR)
    val rows =
        forecast?.hours.orEmpty()
            .filter { it.timeMillis < now + DAYS_AHEAD * 24 * HOUR }
            .sortedBy { it.timeMillis }
    // The forecast's own hours set the grid; on a dead one the clock does.
    val origin =
        rows.firstOrNull()?.timeMillis?.let { it + Math.floorDiv(now - it, step) * step }
            ?: Math.floorDiv(now, HOUR) * HOUR
    val ahead = rows.filter { it.timeMillis >= origin }.map { it.landHour(step, LandSource.Hourly) }
    // Every hour it had is over: a saved forecast this old has nothing left to say about the days.
    val expired = rows.isNotEmpty() && ahead.isEmpty() && forecast?.building != true
    val past =
        history?.hours.orEmpty()
            .filter { it.timeMillis >= origin - HOURS_BACK * HOUR && it.timeMillis < origin }
            .map { it.landHour(HOUR, LandSource.Station) }
    return LandForecast(
        origin = origin,
        stepMillis = step,
        zone = zone,
        hours =
            grid(past, origin, HOUR, before = true) + grid(ahead, origin, step, before = false),
        days = if (forecast == null || expired) emptyList() else landDays(forecast, zone, now),
        station =
            history?.takeIf { past.any(LandHour::known) }?.let { LandStation(it.stationName, it.distanceKm) },
        observation = forecast?.observation,
        hoursBuilding = forecast?.building == true,
        daysBuilding = forecast?.dailyBuilding == true,
    )
}

/**
 * [known] hours on an unbroken row of [step]s that ends or begins at [origin]. Unknown hours stand
 * between known ones and next to now, but not beyond the first or last thing known.
 */
private fun grid(known: List<LandHour>, origin: Long, step: Long, before: Boolean): List<LandHour> {
    val byIndex =
        known
            .filter(LandHour::known)
            .distinctBy { Math.floorDiv(it.start - origin, step) }
            .associateBy { Math.floorDiv(it.start - origin, step) }
    if (byIndex.isEmpty()) return emptyList()
    val range = if (before) byIndex.keys.min()..-1L else 0L..byIndex.keys.max()
    return range.map {
        val start = origin + it * step
        byIndex[it]?.copy(start = start, end = start + step) ?: LandHour(start, start + step)
    }
}

private fun WeatherHour.landHour(step: Long, source: LandSource): LandHour {
    fun mark(value: Double?) = LandValue.of(value, source)
    return LandHour(
        timeMillis,
        timeMillis + step,
        tempF = mark(tempF),
        dewpointF = mark(dewpointF),
        windMph = mark(windMph),
        gustMph = mark(gustMph),
        windFrom = mark(windFrom),
        cloud = mark(cloud),
        precipIn = mark(precipIn),
        snowIn = mark(snowIn),
        reflectivityDbz = mark(reflectivityDbz),
        thunder = mark(thunder),
        snowy = snowy,
        text = text.takeIf { source == LandSource.Station },
    )
}

private fun landDays(forecast: Forecast, zone: ZoneId, now: Long): List<LandDay> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    // A high or low the day lacks may be read off its hours, if every one of them is there.
    val fromHours = dailyTemperatureForecasts(forecast, now).associateBy { it.day.date }
    fun midnight(date: LocalDate) = date.atStartOfDay(zone).toInstant().toEpochMilli()
    fun mark(value: Double?) = LandValue.of(value, LandSource.Daily)
    val known =
        forecast.days
            .mapNotNull { day ->
                val date = runCatching { LocalDate.parse(day.date) }.getOrNull() ?: return@mapNotNull null
                if (date > today.plusDays(DAYS_AHEAD)) return@mapNotNull null
                val recovered =
                    fromHours[day.date]?.takeIf { it.period == DailyTemperaturePeriod.FULL_DAY }?.day
                fun orHours(daily: Double?, hourly: Double?) =
                    mark(daily).takeIf { it != LandValue.Unknown } ?: LandValue.of(hourly, LandSource.Hourly)
                LandDay(
                    date,
                    midnight(date),
                    midnight(date.plusDays(1)),
                    highF = orHours(day.highF, recovered?.highF),
                    lowF = orHours(day.lowF, recovered?.lowF),
                    cloud = mark(day.cloud),
                    windMph = mark(day.windMph),
                    gustMph = mark(day.gustMph),
                    precipIn = mark(day.precipIn),
                    snowIn = mark(day.snowIn),
                    chance = mark(day.pop),
                    nightChance = mark(day.nightPop),
                    precipType = day.precipType,
                )
            }
            .filter(LandDay::known)
            .distinctBy { it.date }
            .associateBy { it.date }
    val last = known.keys.maxOrNull() ?: return emptyList()
    return generateSequence(today) { it.plusDays(1) }
        .takeWhile { it <= last }
        .map { known[it] ?: LandDay(it, midnight(it), midnight(it.plusDays(1))) }
        .toList()
}
