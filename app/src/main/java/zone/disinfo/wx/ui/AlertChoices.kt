package zone.disinfo.wx.ui

import java.util.Locale
import kotlin.math.abs
import zone.disinfo.wx.alerts.AlertRules
import zone.disinfo.wx.data.*

/** Slider stops for alert thresholds: round numbers in the units shown, stored in API units. */
internal object ThresholdStops {
    /** The smallest amount a gauge or model reports, so it means "any". */
    const val ANY_RAIN = 0.01
    const val ANY_SNOW = 0.1

    fun rain(units: DisplayUnits): List<Double> =
        listOf(ANY_RAIN) +
            if (units.precipitationUnit == PrecipitationUnit.MM) (1..25).map { it / 25.4 }
            else (1..20).map { it * 0.05 }

    fun snow(units: DisplayUnits): List<Double> =
        listOf(ANY_SNOW) +
            if (units.precipitationUnit == PrecipitationUnit.MM) (1..20).map { it * 0.5 / 2.54 }
            else (1..16).map { it * 0.25 }

    fun wind(units: DisplayUnits): List<Double> =
        when (units.windUnit) {
            WindUnit.MPH -> 10..80
            WindUnit.KMH -> 15..130
            WindUnit.KNOTS -> 10..70
        }
            .step(5)
            .map { it / units.windUnit.factor }

    fun heat(units: DisplayUnits): List<Double> = temperatures(units, 65..115, 18..46)

    fun cold(units: DisplayUnits): List<Double> = temperatures(units, -20..50, -30..10)

    private fun temperatures(units: DisplayUnits, f: IntRange, c: IntRange): List<Double> =
        if (units.temperatureUnit == TemperatureUnit.C) c.map { it * 9 / 5.0 + 32 }
        else f.map { it.toDouble() }

    fun nearest(stops: List<Double>, value: Double): Int =
        stops.indices.minBy { abs(stops[it] - value) }
}

internal fun rainThreshold(inches: Double, units: DisplayUnits): String =
    if (inches <= ThresholdStops.ANY_RAIN) "Any amount" else "${rain(inches, units)} in an hour"

internal fun temperatureThreshold(f: Double, units: DisplayUnits): String =
    degrees(f, units) + units.temperatureUnit.code

internal fun snowThreshold(inches: Double, units: DisplayUnits): String =
    when {
        inches <= ThresholdStops.ANY_SNOW -> "Any amount"
        units.precipitationUnit == PrecipitationUnit.MM -> "${rain(inches, units, true)} in an hour"
        else -> String.format(Locale.US, "%.2f\" in an hour", inches)
    }

internal fun quietHour(hour: Int, units: DisplayUnits): String =
    if (units.clockFormat == ClockFormat.H24) "%02d:00".format(Locale.US, hour)
    else "${(hour + 11) % 12 + 1} ${if (hour < 12) "AM" else "PM"}"

internal fun quietRange(alerts: AlertSettings, units: DisplayUnits): String =
    if (alerts.quietStartHour == alerts.quietEndHour)
        "All day, because both times are the same"
    else
        "${quietHour(alerts.quietStartHour, units)} to ${quietHour(alerts.quietEndHour, units)}, " +
            "this phone's time"

internal fun shortName(place: Place): String = place.name.substringBefore(',')

private fun joined(names: List<String>): String =
    when {
        names.size < 2 -> names.joinToString()
        names.size == 2 -> "${names[0]} and ${names[1]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
    }

/** One sentence on whether anything can be sent, and to where. */
internal fun alertOverview(
    settings: AppSettings,
    blocked: Boolean,
    locationWorks: Boolean,
    now: Long,
): String {
    val alerts = settings.alerts
    val targets =
        settings.places.filter { it.id in alerts.enabledPlaceIds }.map(::shortName) +
            listOfNotNull(
                "your location".takeIf { alerts.currentLocationEnabled && locationWorks }
            )
    return when {
        !alerts.enabled -> "Off. Your choices below are kept."
        blocked -> "On, but nothing can be sent."
        targets.isEmpty() && settings.locationEnabled && alerts.currentLocationEnabled ->
            "On, but your location is paused. See Where."
        targets.isEmpty() -> "On, but no place is chosen under Where."
        alerts.types.isEmpty() -> "On, but nothing is chosen under What."
        AlertRules.quietNow(alerts, now) ->
            "On for ${joined(targets)}. Quiet " +
                if (alerts.quietStartHour == alerts.quietEndHour) "all day."
                else "until ${quietHour(alerts.quietEndHour, settings.displayUnits)}."
        else -> "On for ${joined(targets)}."
    }
}

internal enum class LocationFix(val label: String) {
    USE("Use my location"),
    REFRESH("Refresh my position"),
    ALWAYS("Allow all the time"),
    APP_SETTINGS("Open Android settings"),
    DEVICE_SETTINGS("Turn on phone location"),
}

/** [works] is whether a check made now could use the position. */
internal data class LocationNote(
    val text: String,
    val fix: LocationFix? = null,
    val works: Boolean = false,
)

/** What Android currently allows, read from the system rather than from our own settings. */
internal data class LocationPermission(
    val foreground: Boolean,
    val background: Boolean,
    val deviceOn: Boolean,
)

internal fun currentLocationNote(
    settings: AppSettings,
    permission: LocationPermission,
    now: Long,
): LocationNote {
    val position = settings.currentPlace
    return when {
        !settings.locationEnabled ->
            LocationNote("Off, because this app isn't using your location.", LocationFix.USE)
        !permission.foreground ->
            LocationNote("Android isn't sharing your location.", LocationFix.USE)
        settings.backgroundLocationEnabled ->
            if (permission.background && permission.deviceOn)
                LocationNote("Checks your position each time.", works = true)
            else LocationNote("Needs Follow me as I move, below, to work.")
        position == null -> LocationNote("No position yet.", LocationFix.USE)
        !AlertRules.locationIsFresh(position, now) ->
            LocationNote(
                "Your last position is more than 6 hours old, so alerts skip it.",
                LocationFix.REFRESH,
            )
        else ->
            LocationNote(
                "Uses your position from ${settings.displayUnits.timeOf(position.updatedAt)} for up to 6 hours.",
                LocationFix.REFRESH,
                works = true,
            )
    }
}

internal fun movingLocationNote(
    settings: AppSettings,
    permission: LocationPermission,
): LocationNote =
    when {
        !settings.backgroundLocationEnabled ->
            LocationNote("Optional. Checks your position when the app is closed.")
        !permission.foreground || !permission.background ->
            LocationNote(
                "Paused. Android has to allow location all the time.",
                LocationFix.ALWAYS,
            )
        !permission.deviceOn ->
            LocationNote("Paused. This phone's location is off.", LocationFix.DEVICE_SETTINGS)
        else -> LocationNote("On. Checks your position when the app is closed.", works = true)
    }

internal fun lastCheck(summary: String, checkedAt: Long, now: Long, units: DisplayUnits): String {
    if (checkedAt <= 0) return "No check yet"
    val zone = java.time.ZoneId.systemDefault().id
    val day =
        if (weatherDate(checkedAt, zone) == weatherDate(now, zone)) ""
        else clock(checkedAt, zone, "EEE") + " "
    val time = day + units.timeOf(checkedAt)
    return when {
        summary.startsWith("Checked") -> "Last check $time. $summary"
        // Written while notifications were off; the check that replaces it is on its way.
        summary == "Alerts are off" -> "Waiting for the first check"
        else -> "At $time: $summary"
    }
}
