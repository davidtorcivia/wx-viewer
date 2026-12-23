package zone.disinfo.wx.alerts

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AlertType
import zone.disinfo.wx.data.DisplayUnits

/** Notification copy: the title says what and where, the text says when and how sure. */
internal object AlertText {
    fun title(candidate: AlertCandidate, units: DisplayUnits): String {
        val value = candidate.value ?: 0.0
        val what =
            when (candidate.type) {
                AlertType.RADAR_RAIN,
                AlertType.RADAR_SNOW,
                AlertType.RADAR_WET_SNOW,
                AlertType.RADAR_SLEET,
                AlertType.RADAR_FREEZING_RAIN -> {
                    val kind = candidate.radarKind?.label ?: "precipitation"
                    kind.replaceFirstChar { it.uppercase() } +
                        // The kind is the worst of the spell; it may start as something else.
                        if (
                            candidate.radarHasTypedRates &&
                                candidate.radarOnsetKind != candidate.radarKind
                        )
                            " possible"
                        else " soon"
                }
                AlertType.RAIN -> "Rain forecast"
                AlertType.SNOW -> "Snow forecast"
                AlertType.WIND -> "Wind to ${wind(value, units)}"
                AlertType.HEAT -> "Heat to ${degrees(value, units)}"
                AlertType.COLD -> "Cold to ${degrees(value, units)}"
                // Feed titles run on: "... Warning issued <date> until <date> by NWS <office>".
                AlertType.OFFICIAL ->
                    candidate.warningTitle
                        ?.substringBefore(" issued ")
                        ?.trim()
                        ?.take(120)
                        ?.ifEmpty { null } ?: "Official weather warning"
            }
        return "$what · ${candidate.place.name}"
    }

    fun body(
        candidate: AlertCandidate,
        settings: AlertSettings,
        units: DisplayUnits,
        now: Long,
        device: ZoneId = ZoneId.systemDefault(),
    ): String {
        if (candidate.type in RadarRainAlerts.types)
            return RadarRainAlerts.notificationText(candidate, now, units, device)
        if (candidate.type == AlertType.OFFICIAL) {
            // The feed does not say which zone the place is in, so name the one used.
            val span = span(candidate, units, now, device)
            return "${span.replaceFirstChar { it.uppercase() }} ${zoneName(candidate.startsAt, device)}. " +
                (candidate.warningDescription?.trim()?.take(600)?.ifEmpty { null }
                    ?: "Open the app for details.")
        }
        val zone = runCatching { ZoneId.of(candidate.timeZone) }.getOrDefault(device)
        val at = Instant.ofEpochMilli(candidate.startsAt)
        val span =
            span(candidate, units, now, zone) +
                if (zone.rules.getOffset(at) == device.rules.getOffset(at)) ""
                else " ${zoneName(candidate.startsAt, zone)}"
        val peakAt = candidate.peakAt
        fun peak(word: String): String =
            when {
                peakAt == null || candidate.expiresAt - candidate.startsAt <= AlertRules.HOUR -> ""
                peakAt <= now -> ", $word this hour"
                else ->
                    ", $word around ${dayAndHour(peakAt, maxOf(now, candidate.startsAt), now, units, zone)}"
            }
        val value = candidate.value ?: 0.0
        val text =
            when (candidate.type) {
                AlertType.WIND ->
                    "${wind(settings.windThresholdMph, units)} or more $span${peak("strongest")}"
                AlertType.HEAT ->
                    "${degrees(settings.heatThresholdF, units)} or hotter $span${peak("hottest")}"
                AlertType.COLD ->
                    "${degrees(settings.coldThresholdF, units)} or colder $span${peak("coldest")}"
                else ->
                    "Expected $span${peak("heaviest")}. " +
                        "Up to ${units.precip(value, snow = candidate.type == AlertType.SNOW)} in an hour"
            }
        return "$text. From the hourly forecast model; timing can shift."
    }

    /** "from Mon 11 PM to Thu 9 AM", or "until 6 PM" once it has begun. */
    private fun span(
        candidate: AlertCandidate,
        units: DisplayUnits,
        now: Long,
        zone: ZoneId,
    ): String {
        val started = candidate.startsAt <= now
        val end =
            dayAndHour(candidate.expiresAt, maxOf(now, candidate.startsAt), now, units, zone)
        val atLeast = if (candidate.openEnded) "at least " else ""
        return if (started) "until $atLeast$end"
        else "from ${dayAndHour(candidate.startsAt, null, now, units, zone)} to $atLeast$end"
    }

    /** Leaves out the day when it is the same as [sameDayAs]. */
    private fun dayAndHour(
        at: Long,
        sameDayAs: Long?,
        now: Long,
        units: DisplayUnits,
        zone: ZoneId,
    ): String {
        val time = Instant.ofEpochMilli(at).atZone(zone)
        val hour = if (time.minute == 0) units.hourText(at, zone.id) else units.timeOf(at, zone.id)
        val other = sameDayAs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        if (other == time.toLocalDate()) return hour
        // River flood warnings run for weeks, where a weekday alone would mislead.
        val day = if (at - now < 6 * 24 * AlertRules.HOUR) "EEE" else "MMM d,"
        return "${DateTimeFormatter.ofPattern(day, Locale.US).format(time)} $hour"
    }

    private fun zoneName(at: Long, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("z", Locale.US).format(Instant.ofEpochMilli(at).atZone(zone))

    private fun degrees(f: Double, units: DisplayUnits): String =
        "${units.toTemp(f).roundToInt()}°${units.temperatureUnit.code}"

    private fun wind(mph: Double, units: DisplayUnits): String =
        "${units.toWind(mph).roundToInt()} ${units.windLabel}"
}
