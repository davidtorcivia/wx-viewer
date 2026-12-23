package zone.disinfo.wx.alerts

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AlertType
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.Forecast
import zone.disinfo.wx.data.OfficialAlert
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.WeatherHour

/**
 * Pure alert rules. API values remain in Fahrenheit, inches and mph regardless of display units.
 */
object AlertRules {
    const val HOUR = 3_600_000L
    const val MAX_CURRENT_LOCATION_AGE = 6 * HOUR
    const val MAX_MODEL_AGE = 18 * HOUR
    const val MAX_FETCH_AGE = HOUR
    /** An hour or two back under a threshold does not end a cold, windy or wet spell. */
    const val SPELL_GAP = 2 * HOUR
    private const val SAME_PLACE_KM = 5.0
    private const val CLOCK_TOLERANCE = 5 * 60_000L

    fun targets(settings: AppSettings, now: Long, hasLocationPermission: Boolean): List<Place> {
        if (!settings.alerts.enabled) return emptyList()
        val saved =
            settings.places
                .filter { it.id in settings.alerts.enabledPlaceIds && validPoint(it) }
                .map { it.copy(isCurrent = false) }
        val current =
            settings.currentPlace
                ?.takeIf {
                    settings.locationEnabled &&
                        settings.alerts.currentLocationEnabled &&
                        hasLocationPermission &&
                        validPoint(it) &&
                        locationIsFresh(it, now)
                }
                ?.copy(isCurrent = true)
        return (saved + listOfNotNull(current)).distinctBy { targetKey(it) }
    }

    fun locationIsFresh(place: Place, now: Long): Boolean =
        place.updatedAt > 0 &&
            place.updatedAt <= now + CLOCK_TOLERANCE &&
            now - place.updatedAt <= MAX_CURRENT_LOCATION_AGE

    fun validPoint(place: Place): Boolean =
        place.lat.isFinite() &&
            place.lon.isFinite() &&
            place.lat in -90.0..90.0 &&
            place.lon in -180.0..180.0

    fun quietNow(
        settings: AlertSettings,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!settings.quietHoursEnabled) return false
        val start = settings.quietStartHour.coerceIn(0, 23)
        val end = settings.quietEndHour.coerceIn(0, 23)
        val hour = Instant.ofEpochMilli(now).atZone(zone).hour
        // Equal endpoints mean quiet all day, rather than unexpectedly sending alerts.
        return when {
            start == end -> true
            start < end -> hour >= start && hour < end
            else -> hour >= start || hour < end
        }
    }

    /** Quiet hours hold back everything except severe and extreme official warnings. */
    fun silenced(
        candidate: AlertCandidate,
        settings: AlertSettings,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean =
        quietNow(settings, now, zone) &&
            !(candidate.type == AlertType.OFFICIAL &&
                candidate.warningSeverity?.lowercase(Locale.ROOT) in setOf("severe", "extreme"))

    fun modelRunMillis(run: String?): Long? =
        run?.takeIf { it.matches(Regex("[0-9]{10}")) }
            ?.let {
                runCatching {
                    LocalDate.parse(it.take(8), DateTimeFormatter.BASIC_ISO_DATE)
                        .atTime(it.takeLast(2).toInt(), 0)
                        .toInstant(ZoneOffset.UTC)
                        .toEpochMilli()
                }
                    .getOrNull()
            }

    fun forecastIsFresh(forecast: Forecast, now: Long): Boolean {
        val runAt = modelRunMillis(forecast.sourceRun) ?: return false
        return !forecast.building &&
            forecast.fetchedAt > 0 &&
            forecast.fetchedAt <= now + CLOCK_TOLERANCE &&
            now - forecast.fetchedAt <= MAX_FETCH_AGE &&
            runAt <= now + CLOCK_TOLERANCE &&
            now - runAt <= MAX_MODEL_AGE
    }

    fun forecastCandidates(
        place: Place,
        forecast: Forecast,
        settings: AlertSettings,
        now: Long,
    ): List<AlertCandidate> {
        if (!settings.enabled || !forecastIsFresh(forecast, now)) return emptyList()
        val until = now + settings.lookaheadHours.coerceIn(1, 72) * HOUR
        val hours = forecast.hours.sortedBy { it.timeMillis }
        return listOf(
                AlertType.RAIN,
                AlertType.SNOW,
                AlertType.WIND,
                AlertType.HEAT,
                AlertType.COLD,
            )
            .filter { it in settings.types }
            .mapNotNull { type ->
                val matching = hours.filter {
                    windowEnd(it, type) > now && matches(it, type, settings)
                }
                val first =
                    matching.firstOrNull()?.takeIf { windowStart(it, type) <= until }
                        ?: return@mapNotNull null
                // The lookahead decides when to speak up; the spell itself runs as long as the
                // forecast says it does.
                val spell = mutableListOf(first)
                for (hour in matching.drop(1)) {
                    if (windowStart(hour, type) - windowEnd(spell.last(), type) > SPELL_GAP) break
                    spell += hour
                }
                val peak =
                    if (type == AlertType.COLD) spell.minBy { value(it, type) ?: 0.0 }
                    else spell.maxBy { value(it, type) ?: 0.0 }
                val start = windowStart(first, type)
                AlertCandidate(
                    place = place,
                    type = type,
                    eventId = "${type.name}:$start",
                    startsAt = start,
                    expiresAt = windowEnd(spell.last(), type),
                    value = value(peak, type),
                    timeZone = forecast.timeZone,
                    peakAt = windowStart(peak, type),
                    openEnded = spell.last() === hours.last { value(it, type) != null },
                )
            }
    }

    // qpf/snow are accumulation ending at the model timestamp; instantaneous temperature/wind
    // samples describe their following hourly window.
    private fun accumulates(type: AlertType) = type == AlertType.RAIN || type == AlertType.SNOW

    private fun windowStart(hour: WeatherHour, type: AlertType): Long =
        hour.timeMillis - if (accumulates(type)) HOUR else 0

    private fun windowEnd(hour: WeatherHour, type: AlertType): Long = windowStart(hour, type) + HOUR

    fun warningCandidates(
        place: Place,
        warnings: List<OfficialAlert>,
        settings: AlertSettings,
        now: Long,
    ): List<AlertCandidate> {
        if (!settings.enabled || AlertType.OFFICIAL !in settings.types) return emptyList()
        val until = now + settings.lookaheadHours.coerceIn(1, 72) * HOUR
        // The repository must already have applied polygon containment, including holes,
        // and rejected stale warning-feed responses. Never treat query radius as coverage.
        return warnings
            .asSequence()
            .filter {
                it.id.isNotBlank() &&
                    it.expiresAt != null &&
                    it.expiresAt > now &&
                    (it.onsetAt == null || it.onsetAt <= until)
            }
            .distinctBy { it.id }
            .take(20)
            .map {
                AlertCandidate(
                    place,
                    AlertType.OFFICIAL,
                    it.id,
                    it.onsetAt ?: now,
                    requireNotNull(it.expiresAt),
                    warningTitle = it.title,
                    warningDescription = it.description,
                    warningSeverity = it.severity,
                )
            }
            .toList()
    }

    private fun matches(hour: WeatherHour, type: AlertType, settings: AlertSettings): Boolean {
        val value = value(hour, type) ?: return false
        return when (type) {
            // A missing snow classification is unknown, not evidence that precipitation is rain.
            AlertType.RAIN ->
                hour.snowy == false &&
                    settings.rainThresholdIn.finitePositive() &&
                    value >= settings.rainThresholdIn
            AlertType.SNOW ->
                settings.snowThresholdIn.finitePositive() && value >= settings.snowThresholdIn
            AlertType.WIND ->
                settings.windThresholdMph.finitePositive() && value >= settings.windThresholdMph
            AlertType.HEAT -> settings.heatThresholdF.isFinite() && value >= settings.heatThresholdF
            AlertType.COLD -> settings.coldThresholdF.isFinite() && value <= settings.coldThresholdF
            AlertType.OFFICIAL,
            AlertType.RADAR_RAIN,
            AlertType.RADAR_SNOW,
            AlertType.RADAR_WET_SNOW,
            AlertType.RADAR_SLEET,
            AlertType.RADAR_FREEZING_RAIN -> false
        }
    }

    private fun Double.finitePositive() = isFinite() && this > 0

    private fun value(hour: WeatherHour, type: AlertType): Double? =
        when (type) {
            AlertType.RAIN -> hour.precipIn
            AlertType.SNOW -> hour.snowIn
            AlertType.WIND ->
                listOfNotNull(hour.gustMph, hour.windMph).filter { it.isFinite() }.maxOrNull()
            AlertType.HEAT,
            AlertType.COLD -> hour.tempF
            AlertType.OFFICIAL,
            AlertType.RADAR_RAIN,
            AlertType.RADAR_SNOW,
            AlertType.RADAR_WET_SNOW,
            AlertType.RADAR_SLEET,
            AlertType.RADAR_FREEZING_RAIN -> null
        }?.takeIf { it.isFinite() }

    fun targetKey(place: Place): String = if (place.isCurrent) "current" else "saved:${place.id}"

    /** Current position standing at a saved alert place; both would describe the same weather. */
    fun savedTwin(targets: List<Place>): Place? {
        val here = targets.firstOrNull { it.isCurrent } ?: return null
        fun away(place: Place) = distanceKm(place.lat, place.lon, here.lat, here.lon)
        return targets
            .filter { !it.isCurrent && away(it) <= SAME_PLACE_KM }
            .minByOrNull(::away)
    }

    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val a =
            sin(Math.toRadians(lat2 - lat1) / 2).pow(2) +
                cos(Math.toRadians(lat1)) *
                    cos(Math.toRadians(lat2)) *
                    sin(Math.toRadians(lon2 - lon1) / 2).pow(2)
        return 2 * 6371.0 * asin(sqrt(a.coerceAtMost(1.0)))
    }
}

data class AlertCandidate(
    val place: Place,
    val type: AlertType,
    val eventId: String,
    val startsAt: Long,
    val expiresAt: Long,
    val value: Double? = null,
    val timeZone: String = "UTC",
    val warningTitle: String? = null,
    val warningDescription: String? = null,
    val radarScanMillis: Long? = null,
    val radarPeak: String? = null,
    val radarText: String? = null,
    val radarKind: zone.disinfo.wx.data.PrecipKind? = null,
    val radarOnsetKind: zone.disinfo.wx.data.PrecipKind? = null,
    val radarRateMmH: Double? = null,
    val radarHasTypedRates: Boolean = false,
    /** Start of the hour holding [value], the worst of the spell. */
    val peakAt: Long? = null,
    /** The spell was still going at the last hour the forecast covers. */
    val openEnded: Boolean = false,
    val warningSeverity: String? = null,
)

/** Small persisted ledger: event identity excludes model-run ID so new runs do not spam. */
data class AlertRecord(
    val eventKey: String,
    val familyKey: String,
    val deliveredAt: Long,
    val retainUntil: Long,
    val episodeEndsAt: Long = 0,
    val firstClearScanMillis: Long? = null,
    val episodeStartsAt: Long = 0,
    val peakValue: Double? = null,
    val lastWetMillis: Long? = null,
    /** Where a current-location alert was sent, to about 1 km. Null for other alerts. */
    val anchorLat: Double? = null,
    val anchorLon: Double? = null,
) {
    /**
     * Distance from where the alert was sent, not a map grid: a fix that wanders over a grid line
     * is still the same place.
     */
    internal fun covers(place: Place): Boolean =
        anchorLat == null ||
            anchorLon == null ||
            AlertRules.distanceKm(anchorLat, anchorLon, place.lat, place.lon) <= AREA_KM

    private companion object {
        const val AREA_KM = 12.0
    }
}

object AlertDedupe {
    // Up to 50 saved places plus current location can each have 20 active warnings.
    // Keep room for those and recent model events, or a valid large list will replay
    // warnings solely because earlier candidates were evicted during the same check.
    const val MAX_RECORDS = 4096
    const val RETENTION_MILLIS = 14 * 24 * AlertRules.HOUR
    const val WEATHER_COOLDOWN_MILLIS = 6 * AlertRules.HOUR

    fun familyKey(server: String, candidate: AlertCandidate): String =
        "$server|${AlertRules.targetKey(candidate.place)}|${if (candidate.type in RadarRainAlerts.types) RadarRainAlerts.FAMILY else candidate.type.name}"

    fun eventKey(server: String, candidate: AlertCandidate): String {
        val place = candidate.place
        val area =
            if (place.isCurrent && candidate.type != AlertType.OFFICIAL)
                "|${anchor(place.lat)},${anchor(place.lon)}"
            else ""
        return familyKey(server, candidate) +
            area +
            "|" +
            if (candidate.type in RadarRainAlerts.types) "wet-spell" else candidate.eventId
    }

    fun shouldSend(
        server: String,
        candidate: AlertCandidate,
        records: List<AlertRecord>,
        now: Long,
    ): Boolean {
        if (candidate.expiresAt <= now) return false
        val radar = candidate.type in RadarRainAlerts.types
        if (radar) {
            if (candidate.startsAt <= now) return false
            val scan = candidate.radarScanMillis ?: return false
            if (
                scan > now + zone.disinfo.wx.data.RainNowcast.CLOCK_TOLERANCE_MILLIS ||
                    now - scan > zone.disinfo.wx.data.RainNowcast.MAX_SCAN_AGE_MILLIS
            )
                return false
        }
        val family = familyKey(server, candidate)
        val sent =
            prune(records, now).filter { it.familyKey == family && it.covers(candidate.place) }
        if (candidate.type == AlertType.OFFICIAL)
            return sent.none { it.eventKey == eventKey(server, candidate) }
        // One alert per wet spell; RadarRainAlerts.reconcileSpell removes the record once it ends.
        if (radar) return sent.isEmpty()
        val sameSpell = sent.filter { it.overlaps(candidate) }
        return if (sameSpell.isEmpty())
            sent.none { now - it.deliveredAt < WEATHER_COOLDOWN_MILLIS }
        else sameSpell.all { escalated(candidate, it.peakValue) }
    }

    /**
     * A spell already announced stays announced while later model runs move its ends. Its start is
     * no identity: for ongoing weather it slides forward every hour.
     */
    fun followSpell(
        server: String,
        candidate: AlertCandidate,
        records: List<AlertRecord>,
    ): List<AlertRecord> {
        if (candidate.type == AlertType.OFFICIAL || candidate.type in RadarRainAlerts.types)
            return records
        val family = familyKey(server, candidate)
        return records.map {
            if (it.familyKey == family && it.covers(candidate.place) && it.overlaps(candidate))
                it.copy(
                    episodeStartsAt = minOf(it.episodeStartsAt, candidate.startsAt),
                    episodeEndsAt = maxOf(it.episodeEndsAt, candidate.expiresAt),
                )
            else it
        }
    }

    private fun AlertRecord.overlaps(candidate: AlertCandidate): Boolean =
        candidate.startsAt <= episodeEndsAt + AlertRules.SPELL_GAP &&
            candidate.expiresAt >= episodeStartsAt - AlertRules.SPELL_GAP

    /** Much worse than the person was told, not the usual drift between model runs. */
    private fun escalated(candidate: AlertCandidate, told: Double?): Boolean {
        val value = candidate.value ?: return false
        if (told == null) return false
        return when (candidate.type) {
            AlertType.COLD -> value <= told - 10
            AlertType.HEAT -> value >= told + 10
            AlertType.WIND -> value >= told + 15
            AlertType.RAIN -> value >= 2 * told && value >= told + 0.25
            AlertType.SNOW -> value >= 2 * told && value >= told + 1
            else -> false
        }
    }

    fun record(server: String, candidate: AlertCandidate, now: Long): AlertRecord {
        val official = candidate.type == AlertType.OFFICIAL
        val anchored = candidate.place.isCurrent && !official
        return AlertRecord(
            eventKey(server, candidate),
            familyKey(server, candidate),
            now,
            now + RETENTION_MILLIS,
            episodeEndsAt = if (official) 0 else candidate.expiresAt,
            episodeStartsAt = if (official) 0 else candidate.startsAt,
            peakValue = if (official) null else candidate.value,
            anchorLat = if (anchored) anchor(candidate.place.lat).toDouble() else null,
            anchorLon = if (anchored) anchor(candidate.place.lon).toDouble() else null,
        )
    }

    private fun anchor(degrees: Double): String = String.format(Locale.ROOT, "%.2f", degrees)

    fun prune(records: List<AlertRecord>, now: Long): List<AlertRecord> =
        records
            .asSequence()
            .filter {
                it.retainUntil > now &&
                    it.deliveredAt <= now + 5 * 60_000 &&
                    it.deliveredAt >= now - RETENTION_MILLIS
            }
            .distinctBy { it.eventKey }
            .sortedByDescending { it.deliveredAt }
            .take(MAX_RECORDS)
            .toList()
}
