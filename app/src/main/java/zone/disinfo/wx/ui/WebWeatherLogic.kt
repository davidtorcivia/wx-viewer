package zone.disinfo.wx.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.*
import zone.disinfo.wx.data.*

internal const val WX_HOUR = 3_600_000L

internal fun weatherRowAt(hours: List<WeatherHour>, time: Long): WeatherHour? =
    hours.lastOrNull { it.timeMillis <= time }?.takeIf { time < it.timeMillis + WX_HOUR }

internal fun weatherDate(time: Long, zone: String): LocalDate =
    Instant.ofEpochMilli(time)
        .atZone(runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.of("UTC")))
        .toLocalDate()

internal fun weatherDayTime(day: WeatherDay, zone: String): Long =
    LocalDate.parse(day.date)
        .atTime(12, 0)
        .atZone(runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.of("UTC")))
        .toInstant()
        .toEpochMilli()

internal fun wetHour(row: WeatherHour): Boolean =
    (row.precipIn ?: 0.0) >= .01 || (row.reflectivityDbz ?: -30.0) >= 20

internal fun weatherSky(cloud: Double?, night: Boolean): String =
    when {
        cloud == null -> ""
        cloud < 20 -> if (night) "Clear" else "Sunny"
        cloud < 60 -> "Partly cloudy"
        cloud < 90 -> "Mostly cloudy"
        else -> "Overcast"
    }

internal fun weatherCondition(row: WeatherHour?, night: Boolean): String {
    row ?: return ""
    if (wetHour(row)) {
        if ((row.reflectivityDbz ?: -30.0) >= 50 && row.snowy != true) return "Thunderstorms"
        val amount = row.precipIn ?: 0.0
        return if (row.snowy == true)
            when {
                amount >= .1 -> "Heavy snow"
                amount >= .03 -> "Snow"
                else -> "Light snow"
            }
        else
            when {
                amount >= .3 -> "Heavy rain"
                amount >= .1 -> "Rain"
                else -> "Light rain"
            }
    }
    return weatherSky(row.cloud, night)
}

internal fun observationRow(
    forecast: Forecast, now: Long = System.currentTimeMillis(),
): WeatherHour? {
    // An expired first forecast hour must never masquerade as current weather.
    val first = weatherRowAt(forecast.hours, now)
    return forecast.observation?.let { o ->
        WeatherHour(
            o.timeMillis,
            o.tempF ?: first?.tempF,
            o.dewpointF ?: first?.dewpointF,
            o.windMph ?: first?.windMph,
            o.gustMph ?: first?.gustMph,
            o.windFrom ?: first?.windFrom,
            o.cloud ?: first?.cloud,
            o.precipIn ?: first?.precipIn,
            o.snowIn ?: first?.snowIn,
            o.snowy ?: first?.snowy,
            o.reflectivityDbz ?: first?.reflectivityDbz,
        )
    } ?: first
}

/** One window of NBM's chance of precipitation. A night is filed under the evening it starts. */
internal data class PrecipPeriod(
    val date: LocalDate,
    val night: Boolean,
    val startMillis: Long,
    val endMillis: Long,
    val chance: Double?,
    val kind: PrecipKind,
)

private fun WeatherDay.precipKind(): PrecipKind? =
    when {
        precipType == "ice" -> PrecipKind.FREEZING_RAIN
        precipType == "snow" || (snowIn ?: 0.0) >= .1 -> PrecipKind.SNOW
        precipType != null -> PrecipKind.RAIN
        else -> null
    }

/**
 * Every day and night window in time order. The server files a night's chance under the morning it
 * ends, so tonight's is in tomorrow's row. The windows are 12z-00z and 00z-12z everywhere except
 * Hawaii, which gets 6 AM-6 PM local.
 */
internal fun precipPeriods(forecast: Forecast): List<PrecipPeriod> {
    val hawaii = forecast.timeZone == "Pacific/Honolulu"
    val zone = ZoneId.of(if (hawaii) forecast.timeZone else "UTC")
    val dawnHour = if (hawaii) 6 else 12
    val rows =
        forecast.days
            .mapNotNull { day ->
                runCatching { LocalDate.parse(day.date) }.getOrNull()?.let { it to day }
            }
            .toMap()
    return rows
        .flatMap { (date, day) ->
            val dawn = date.atTime(dawnHour, 0).atZone(zone)
            fun at(hours: Long) = dawn.plusHours(hours).toInstant().toEpochMilli()
            val evening = date.minusDays(1)
            listOf(
                PrecipPeriod(
                    evening,
                    true,
                    at(-12),
                    at(0),
                    day.nightPop,
                    rows[evening]?.precipKind() ?: day.precipKind() ?: PrecipKind.RAIN,
                ),
                PrecipPeriod(
                    date,
                    false,
                    at(0),
                    at(12),
                    day.pop,
                    day.precipKind() ?: PrecipKind.RAIN,
                ),
            )
        }
        .sortedBy { it.startMillis }
}

/** The wetter of a date's day and the night that follows it, leaving out a window that is over. */
internal fun wettestPeriod(periods: List<PrecipPeriod>, date: LocalDate, now: Long): PrecipPeriod? =
    periods
        .filter { it.date == date && it.endMillis > now && it.chance != null }
        .maxByOrNull { it.chance!! }

internal fun observationAge(time: Long, now: Long): String {
    val minutes = ((now - time) / 60_000.0).roundToInt().coerceAtLeast(0)
    return if (minutes < 2) ""
    else if (minutes < 60) ", $minutes min ago"
    else ", ${minutes/60} h${if(minutes%60 == 0) "" else " ${minutes%60} min"} ago"
}

/**
 * The hours without the model's rain where a live, dry radar covers most of them. A snowstorm under
 * way keeps its hours: radar sees little of the snow in the mountains.
 */
internal fun underRadar(
    hours: List<WeatherHour>,
    live: RainNowcast?,
    storm: Storm?,
    now: Long,
): List<WeatherHour> {
    val samples = live?.freshMinutes(now)
    if (live == null || samples.isNullOrEmpty() || live.rain != null) return hours
    // An unknown minute is not a dry one.
    if (samples.any { it.dbz == null && it.rateMmH == null }) return hours
    if (storm != null && storm.state != StormState.OVER && storm.mostlySnow) return hours
    return hours.map {
        if (it.timeMillis + WX_HOUR / 2 < live.coverageEndsAt && wetHour(it))
            it.copy(precipIn = 0.0, snowIn = 0.0, snowy = false, reflectivityDbz = null)
        else it
    }
}

/** The one thing to know, and the rest of it. */
internal data class HeroStory(val lead: String, val rest: String) {
    val text: String
        get() = listOf(lead, rest).filter { it.isNotBlank() }.joinToString(" ")
}

/**
 * Leads with precipitation that is falling or about to, else the wettest time ahead, else the sky.
 */
internal fun heroStory(
    forecast: Forecast?,
    live: RainNowcast?,
    place: Place,
    units: DisplayUnits,
    now: Long,
): HeroStory {
    forecast ?: return HeroStory("", "")
    val zone = forecast.timeZone
    val current = observationRow(forecast, now)
    val night = webSunAltitude(now, place.lat, place.lon) < -.8
    val ahead =
        underRadar(
            forecast.hours.filter {
                it.timeMillis + WX_HOUR > now && it.timeMillis < now + 12 * WX_HOUR
            },
            live,
            forecast.storm,
            now,
        )
    val model =
        if (ahead.isEmpty()) ""
        else if (wetHour(ahead.first())) {
            val kind = if (ahead.first().snowy == true) "Snow" else "Rain"
            ahead
                .firstOrNull { !wetHour(it) }
                ?.let { "$kind ending around ${units.hourText(it.timeMillis,zone)}" }
                ?: "$kind continuing for the next 12 hours"
        } else
            ahead.firstOrNull(::wetHour)?.let {
                "${if(it.snowy == true) "Snow" else "Rain"} starting around ${units.hourText(it.timeMillis,zone)}"
            } ?: ""
    val samples = live?.freshMinutes(now).orEmpty()
    val wet = samples.any {
        if (live?.hasTypedRates == true) (it.rateMmH ?: -1.0) >= WET_RATE_MMH
        else (it.dbz ?: -100.0) >= 20
    }
    val clock = PlaceClock(zone, now, units)
    val storm =
        forecast.storm?.takeIf { it.state != StormState.OVER && now - it.timeMillis <= 4 * WX_HOUR }
    val stormStart =
        stormFacts(storm, clock)
            .firstOrNull { it.label == "Starts" }
            ?.let {
                "${if (storm?.mostlySnow == true) "Snow" else "Rain"} starting " +
                    it.value.replaceFirstChar { c -> if (it.value[0].isLetter()) c.lowercase() else c.toString() }
            }
    // A pause in the radar's two hours is not the end of a storm that outlasts them.
    val outlasts = live != null && (storm?.endsBy ?: 0) > live.coverageEndsAt
    val soon =
        live?.takeIf { wet }?.let { sourceLiveHeadline(it, now, units, outlasts) }
            ?: when {
                wet -> "Precipitation detected; type or timing is uncertain"
                stormStart != null -> stormStart
                // The storm's own figures say this with a window instead of a single hour.
                storm?.state == StormState.ON -> ""
                else -> model
            }
    val today = weatherDate(now, zone)
    fun name(period: PrecipPeriod): String {
        val days = java.time.temporal.ChronoUnit.DAYS.between(today, period.date)
        if (days == 0L) return if (period.night) "tonight" else "today"
        val time =
            period.date.atTime(12, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        return clock(time, "UTC", if (days <= 6) "EEEE" else "MMM d") +
            if (period.night) " night" else ""
    }
    // Rain already described hour by hour needs no second sentence about the same evening.
    val top =
        precipPeriods(forecast)
            .filter { it.startMillis > now && (it.date > today || soon.isBlank()) }
            .maxByOrNull { it.chance ?: 0.0 }
    val outlook =
        if (top == null) ""
        else {
            val chance = (top.chance ?: 0.0).roundToInt()
            val kind = top.kind.label
            when {
                chance >= 60 ->
                    "${kind.replaceFirstChar{it.uppercase()}} likely ${name(top)} ($chance%)"
                chance >= 30 -> "Chance of $kind ${name(top)}, $chance%"
                chance >= 20 -> "Slight chance of $kind ${name(top)}, $chance%"
                else -> ""
            }
        }
    val ongoing =
        wet && live?.let { nc ->
            nc.rain?.let {
                (it.startMillis ?: nc.timeMillis) <= now &&
                    (it.endMillis ?: nc.coverageEndsAt) > now
            }
        } == true
    val condition =
        when {
            ongoing -> ""
            live != null && current?.let(::wetHour) == true ->
                if (live.rain != null) "" else weatherSky(current.cloud, night)
            else -> weatherCondition(current, night)
        }
    val thunder = live?.lightning?.let { it.recent && (it.km ?: 99.0) <= 16 } == true
    val sky = if (thunder) "Thunderstorms" else condition
    val odds = pickOdds(forecast.odds, clock)?.text.orEmpty()
    val parts = (if (soon.isNotBlank()) listOf(soon, sky, outlook, odds) else listOf(outlook, sky, odds)).filter { it.isNotBlank() }.map { "$it." }
    return HeroStory(parts.firstOrNull().orEmpty(), parts.drop(1).joinToString(" "))
}

internal fun webSunAltitude(time: Long, lat: Double, lon: Double): Double =
    sunAt(time, lon) { dec, ha ->
        val phi = Math.toRadians(lat)
        Math.toDegrees(asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(ha)))
    }

/** How far the sun has gone past its highest stand, in degrees from -180 to 180; 15 of them are an hour. */
internal fun webSunHourAngle(time: Long, lon: Double): Double =
    sunAt(time, lon) { _, ha -> Math.toDegrees(atan2(sin(ha), cos(ha))) }

/** [tell] is given the sun's declination and its hour angle, in radians; the angle may be whole turns off. */
private inline fun sunAt(time: Long, lon: Double, tell: (Double, Double) -> Double): Double {
    val d = time / 86400000.0 - 10957.5
    val g = Math.toRadians(357.529 + .98560028 * d)
    val q = 280.459 + .98564736 * d
    val l = Math.toRadians(q + 1.915 * sin(g) + .020 * sin(2 * g))
    val e = Math.toRadians(23.439 - .00000036 * d)
    val dec = asin(sin(e) * sin(l))
    val ra = atan2(cos(e) * sin(l), cos(l))
    val ha = Math.toRadians(((18.697374558 + 24.06570982441908 * d) % 24) * 15 + lon) - ra
    return tell(dec, ha)
}

/** Mirrors the web's nextHour wording; unknown phase data never becomes invented rain. */
private fun sourceLiveHeadline(
    live: RainNowcast,
    now: Long,
    units: DisplayUnits,
    outlasts: Boolean,
): String? {
    val event = live.activeRain(now) ?: return null
    val start = event.startMillis ?: live.timeMillis
    val at = ((start - live.timeMillis) / 60_000.0).roundToInt().coerceAtLeast(0)
    val kind =
        if (live.hasTypedRates) event.kind?.takeUnless { it == PrecipKind.UNKNOWN } ?: return null
        else if (live.snow.getOrNull(at) == true) PrecipKind.SNOW else PrecipKind.RAIN
    fun span(minutes: Int): String =
        if (minutes < 60) "$minutes min"
        else "${minutes / 60} h${if (minutes % 60 == 0) "" else " ${minutes % 60} min"}"
    fun until(time: Long) = span(((time - now) / 60_000.0).roundToInt().coerceAtLeast(1))
    val label = kind.label
    val what =
        when (event.peak) {
            "heavy" -> "Heavy $label"
            "light" -> "Light $label"
            else -> label.replaceFirstChar { it.uppercase() }
        }
    val lead = live.dbz.size - 1
    val whole =
        when {
            lead == 60 -> "hour"
            lead % 60 != 0 -> span(lead)
            else -> "${lead / 60} hours"
        }
    val sentence =
        if (start > now)
            "$what starting in ${until(start)}" +
                (event.endMillis?.takeUnless { outlasts }?.let {
                    ", for about ${span(((it - start) / 60_000.0).roundToInt())}"
                } ?: "")
        else if (event.endMillis == null) "$what for the next $whole"
        else if (outlasts) what
        else "$what ending in ${until(event.endMillis)}"
    val depth = if (kind.isSnow) (event.rateMmH ?: 0.0) * 10 / 25.4 else 0.0
    return sentence + if (depth >= .1) ", up to ${units.precip(depth, snow = true)} an hour" else ""
}
