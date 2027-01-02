package zone.disinfo.wx.widget

import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import zone.disinfo.wx.WxState
import zone.disinfo.wx.data.*
import zone.disinfo.wx.ui.*
import zone.disinfo.wx.ui.city.SunDays

/** After this an observation gives way to the forecast for the current hour. */
private const val OBSERVATION_LIFE = 90 * 60_000L

internal data class WidgetHour(val label: String, val temperature: String, val tempF: Double?)

/**
 * Everything the widget can say. Lists run from the fullest wording to the shortest, and the
 * painter uses the first that fits.
 */
internal data class WidgetContent(
    val place: List<String> = emptyList(),
    /** Null when there is nothing current to show, and [headline] says why. */
    val temperature: String? = null,
    val tempF: Double? = null,
    val headline: List<String>,
    /** The one [headline] that names only the sky now, said when no wording of the change fits. */
    val condition: String = "",
    val range: List<String> = emptyList(),
    val status: List<String>,
    val hours: List<WidgetHour> = emptyList(),
    /** Null without a place, because no sky can be known. */
    val sky: SkyConditions? = null,
    val description: String,
)

/** The place the app last showed, or the one it would open with. */
internal fun widgetPlace(settings: AppSettings, selectedId: String?): Place? =
    WxState(settings, selectedId.orEmpty()).place

internal fun widgetContent(
    place: Place?,
    cached: CachedForecast?,
    units: DisplayUnits,
    now: Long,
    deviceZone: ZoneId = ZoneId.systemDefault(),
): WidgetContent {
    if (place == null)
        return WidgetContent(
            headline = listOf("No place saved"),
            status = listOf("Tap to choose one"),
            description = "No place saved. Tap to choose one.",
        )
    val names = placeNames(place)
    val spokenName = names.first() + if (place.isCurrent) ", your last known location" else ""
    if (cached == null || cached.isExpired) {
        val headline =
            if (cached == null) listOf("No forecast saved yet", "No forecast yet")
            else listOf("Forecast out of date", "Out of date")
        val status =
            if (cached == null) listOf("Updates when online")
            else savedAge(cached.ageMillis).let { listOf("$it. Tap to update", it) }
        return WidgetContent(
            place = names,
            headline = headline,
            status = status,
            sky = skyConditions(place, null, "UTC", now),
            description = "$spokenName. ${headline.first()}. ${status.first()}.",
        )
    }

    val saved = cached.forecast
    val zone = saved.timeZone
    val hour = weatherRowAt(saved.hours, now)
    val observedAt = saved.observation?.timeMillis
    val forecast =
        if (observedAt != null && now - observedAt > OBSERVATION_LIFE && hour?.tempF != null)
            saved.copy(observation = null)
        else saved
    val current = observationRow(forecast, now)
    val temperature = degrees(current?.tempF, units)
    val night = webSunAltitude(now, place.lat, place.lon) < -.8
    val condition = weatherCondition(current, night)
    val headline = headlines(forecast, condition, place, units, now)
    val range = remainingRange(forecast, units, now)
    val status = statuses(forecast, hour, cached.ageMillis, units, now, deviceZone)
    val ahead =
        saved.hours
            .filter { it.timeMillis > now && it.timeMillis <= now + 12 * WX_HOUR }
            .sortedBy { it.timeMillis }
            .distinctBy { it.timeMillis }
            .take(8)
    val next =
        ahead.take(4).joinToString { "${units.hourText(it.timeMillis, zone)} ${degrees(it.tempF, units)}" }
    return WidgetContent(
        place = names,
        temperature = temperature,
        tempF = current?.tempF,
        headline = headline,
        condition = condition,
        range = range,
        status = status,
        hours =
            ahead.map {
                WidgetHour(units.hourOf(it.timeMillis, zone), degrees(it.tempF, units), it.tempF)
            },
        sky = skyConditions(place, current, zone, now),
        description =
            listOfNotNull(
                    spokenName,
                    if (current?.tempF == null) "Temperature unavailable" else temperature,
                    headline.firstOrNull(),
                    range.firstOrNull(),
                    status.first(),
                    next.takeIf { it.isNotEmpty() }?.let { "Next hours: $it" },
                )
                .joinToString(". ", postfix = "."),
    )
}

/** The place is known even when its weather is not, so the sun and moon are always real. */
private fun skyConditions(place: Place, row: WeatherHour?, zone: String, now: Long): SkyConditions {
    val sunAltitude = webSunAltitude(now, place.lat, place.lon)
    val moonAltitude = webMoonAltitude(now, place)
    val wet = row?.let(::wetHour) == true
    return SkyConditions(
        sunAltitude = sunAltitude,
        cloud = row?.cloud,
        precipitation =
            when {
                !wet -> null
                row?.snowy == true -> PrecipKind.SNOW
                else -> PrecipKind.RAIN
            },
        rateInPerHour = if (wet) row?.precipIn ?: 0.0 else 0.0,
        windMph = row?.windMph,
        sunProgress = sunProgress(place, zone, now),
        moonAltitude = moonAltitude,
        moonProgress =
            if (moonAltitude <= 0) .5f
            else {
                // A moon up at midnight rose on one local day and sets on another.
                val days = listOf(-24, 0, 24).map { webMoonTimes(now + it * WX_HOUR, place, zone) }
                progress(
                    days.mapNotNull { it.up }.filter { it <= now }.maxOrNull(),
                    days.mapNotNull { it.down }.filter { it > now }.minOrNull(),
                    now,
                )
            },
        moonPhase = webMoonPhase(now).phase,
    )
}

/**
 * How much of its way the sun has gone, 0 before it rises and 1 once it has set; the middle on a day that does not see it. The day is the one round the sun's highest stand, for in the
 * far north it sets after midnight, and then the first set of a calendar day comes before its rise.
 */
private fun sunProgress(place: Place, zone: String, now: Long): Float {
    val clock =
        Instant.ofEpochMilli(now)
            .atZone(chartZone(zone))
            .toLocalTime()
            .toNanoOfDay() / 3.6e12
    val sun = SunDays.of(place.lat, place.lon, now, clock, 1).single()
    if (!sun.seen) return .5f
    return ((sun.near(clock) - sun.sunrise) / (sun.sunset - sun.sunrise)).toFloat().coerceIn(0f, 1f)
}

private fun progress(up: Long?, down: Long?, now: Long): Float =
    if (up == null || down == null || down <= up) .5f
    else ((now - up).toFloat() / (down - up)).coerceIn(0f, 1f)

/** "Portland, Multnomah County, Oregon", "Portland, Oregon", "Portland". */
private fun placeNames(place: Place): List<String> {
    // The widget never asks for a location, so it cannot promise this one is current.
    if (place.isCurrent && place.name == "Current location") return listOf("Last known location")
    val parts = place.name.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.size < 2) return listOf(place.name)
    return listOf(place.name, "${parts.first()}, ${parts.last()}", parts.first()).distinct()
}

private fun headlines(
    forecast: Forecast,
    condition: String,
    place: Place,
    units: DisplayUnits,
    now: Long,
): List<String> {
    // The coming days and the storm's own figures belong to the app; a glance needs the sky now and
    // the next change.
    val hours = forecast.copy(days = emptyList(), odds = null, storm = null)
    // The picture already shows the sky now, so the next change outranks naming it.
    val change =
        heroStory(hours, null, place, units, now).lead.removeSuffix(".").takeUnless { it == condition }
            .orEmpty()
    val rest = change.substringAfter(' ')
    val full =
        if (condition.isNotEmpty() && (rest.startsWith("ending") || rest.startsWith("continuing")))
            "$condition, $rest"
        else listOf(condition, change).filter { it.isNotEmpty() }.joinToString(". ")
    val short = change.replace(" starting around", " around").replace(" ending around", " until about")
    return listOf(full, change, short, condition)
        .filter { it.isNotBlank() }
        .distinct()
}

/** Low to high, so the order needs no labels even below zero. Partial coverage says nothing. */
private fun remainingRange(forecast: Forecast, units: DisplayUnits, now: Long): List<String> {
    val today =
        dailyTemperatureForecasts(forecast, now).firstOrNull {
            it.day.date == weatherDate(now, forecast.timeZone).toString()
        } ?: return emptyList()
    val low = today.day.lowF ?: return emptyList()
    val high = today.day.highF ?: return emptyList()
    val from = degrees(low, units)
    val to = degrees(high, units)
    val range = if (from == to) from else "$from to $to"
    return when (today.period) {
        DailyTemperaturePeriod.REST_OF_DAY -> listOf("Rest of day $range", "Later $range", range)
        DailyTemperaturePeriod.FULL_DAY -> listOf("Today $range", range)
        DailyTemperaturePeriod.PARTIAL_REST_OF_DAY -> emptyList()
    }
}

private fun statuses(
    forecast: Forecast,
    hour: WeatherHour?,
    age: Long,
    units: DisplayUnits,
    now: Long,
    deviceZone: ZoneId,
): List<String> {
    val zone = forecast.timeZone
    val instant = Instant.ofEpochMilli(now)
    val elsewhere =
        ZoneId.of(zone).rules.getOffset(instant) != deviceZone.rules.getOffset(instant)
    val suffix = if (elsewhere) " " + clock(now, zone, "z") else ""
    val observation = forecast.observation?.takeIf { it.tempF != null }
    val (label, time) =
        when {
            observation != null -> "Observed" to units.timeOf(observation.timeMillis, zone)
            hour?.tempF != null -> "Forecast for" to units.hourText(hour.timeMillis, zone)
            else -> "Saved" to units.timeOf(forecast.fetchedAt, zone)
        }
    val short = label.replace("Observed", "As of").replace("Forecast for", "For")
    // Below an hour the time beside it is enough, and a still picture cannot count minutes.
    if (age >= WX_HOUR) {
        val saved = savedAge(age)
        return listOf(
            "$label $time$suffix · ${saved.replaceFirstChar { it.lowercase() }}",
            saved,
        )
    }
    return listOf("$label $time$suffix", "$label $time", "$short $time").distinct()
}

private fun savedAge(age: Long): String {
    val hours = (age / WX_HOUR.toDouble()).roundToInt()
    return if (hours < 48) "Saved $hours h ago" else "Saved ${hours / 24} days ago"
}
