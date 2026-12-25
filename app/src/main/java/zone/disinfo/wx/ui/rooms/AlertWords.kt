package zone.disinfo.wx.ui.rooms

import java.util.Locale
import kotlin.math.roundToInt
import zone.disinfo.wx.alerts.AlertRules
import zone.disinfo.wx.alerts.RadarRainAlerts
import zone.disinfo.wx.data.AlertSettings
import zone.disinfo.wx.data.AlertType
import zone.disinfo.wx.data.AppSettings
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.Forecast
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.data.RainIntensity
import zone.disinfo.wx.ui.degrees
import zone.disinfo.wx.ui.ThresholdStops
import zone.disinfo.wx.ui.plumeTime
import zone.disinfo.wx.ui.quietHour
import zone.disinfo.wx.ui.shortName
import zone.disinfo.wx.ui.wind

/** What a word in a sentence of Alerts opens. */
internal enum class AlertChoice(val title: String) {
    Lead("How long before"), Intensity("How heavy"), Kinds("What falls"), Where("Where"), Ahead("How far ahead"), Quiet("Quiet hours"),
    Wind("Wind"), Heat("Hot"), Cold("Cold"), Amount("Downpour"),
}

/** The eight alerts, each a page with one sentence. [types]: the settings behind it; the last two have settings of their own. */
internal enum class AlertPage(val word: String, val types: Set<AlertType>, /** What it says when it is off. */ val off: String) {
    Rain("Rain", RadarRainAlerts.types.toSet(), "Say nothing when rain is near."),
    Warnings("Warnings", setOf(AlertType.OFFICIAL), "Say nothing about official warnings."),
    Quiet("Quiet", emptySet(), "Wake me at any hour."),
    Wind("Wind", setOf(AlertType.WIND), "Say nothing about wind."),
    Hot("Hot", setOf(AlertType.HEAT), "Say nothing about heat."),
    Cold("Cold", setOf(AlertType.COLD), "Say nothing about cold."),
    Downpour("Downpour", setOf(AlertType.RAIN, AlertType.SNOW), "Say nothing about a downpour."),
    WithMe("With me", emptySet(), "Watch only the places I chose.");

    fun isOn(settings: AppSettings): Boolean = when (this) {
        Quiet -> settings.alerts.quietHoursEnabled
        WithMe -> settings.alerts.currentLocationEnabled
        else -> types.any { it in settings.alerts.types }
    }

    /** Only this one goes on or off; every other choice stays as it is. */
    fun turned(settings: AppSettings, on: Boolean): AppSettings = settings.alerts.let { a ->
        settings.copy(alerts = when (this) {
            Quiet -> a.copy(quietHoursEnabled = on)
            WithMe -> a.copy(currentLocationEnabled = on)
            else -> a.copy(types = if (on) a.types + types else a.types - types)
        })
    }
}

/** A piece of a sentence; with a [choice] it is a word that can be changed. */
internal data class AlertWord(val text: String, val choice: AlertChoice? = null)

private fun list(names: List<String>) = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " or " + names.last()

private val KIND_WORDS = linkedMapOf(AlertType.RADAR_RAIN to "rain", AlertType.RADAR_SNOW to "snow", AlertType.RADAR_WET_SNOW to "wet snow", AlertType.RADAR_SLEET to "sleet", AlertType.RADAR_FREEZING_RAIN to "freezing rain")

/** What the live radar is asked for: all five kinds are "rain, snow or ice". */
internal fun kindsWord(types: Set<AlertType>): String {
    val chosen = KIND_WORDS.filterKeys { it in types }.values.toList()
    return if (chosen.size == KIND_WORDS.size) "rain, snow or ice" else if (chosen.size > 3) list(chosen.take(2) + "more") else list(chosen)
}

/** The places that are watched, the phone's own among them. */
internal fun whereWord(settings: AppSettings): String {
    val names = settings.places.filter { it.id in settings.alerts.enabledPlaceIds }.map(::shortName) + listOfNotNull("where I am".takeIf { settings.alerts.currentLocationEnabled })
    return if (names.isEmpty()) "no place yet" else if (names.size > 3) "${names[0]} and ${names.size - 1} more places" else list(names)
}

private fun amount(inches: Double, least: Double, what: String, units: DisplayUnits) =
    if (inches <= least) "any $what" else (if (units.precipitationUnit == PrecipitationUnit.MM) units.precip(inches, what == "snow") else String.format(Locale.US, "%.2f", inches).trimEnd('0').trimEnd('.') + " in") + " of $what"

/** The sentence of [page] while it is on. */
internal fun alertSentence(page: AlertPage, settings: AppSettings): List<AlertWord> {
    val a = settings.alerts
    val units = settings.displayUnits
    fun text(text: String) = AlertWord(text)
    val where = whereWord(settings).let { AlertWord(it, AlertChoice.Where) }
    // "In where I am" is no English.
    val inside = if (where.text.startsWith("where")) " " else " in "
    val before = listOf(text("Tell me up to "), AlertWord(if (a.lookaheadHours == 1) "1 hour" else "${a.lookaheadHours} hours", AlertChoice.Ahead), text(" before "))
    return when (page) {
        AlertPage.Rain -> listOf(
            text("Tell me "), AlertWord("${a.radarLeadMinutes} minutes", AlertChoice.Lead), text(" before "),
            AlertWord(when (a.liveRainIntensity) { RainIntensity.LIGHT -> "any"; RainIntensity.MODERATE -> "steady"; RainIntensity.HEAVY -> "heavy" }, AlertChoice.Intensity), text(" "),
            AlertWord(kindsWord(a.types), AlertChoice.Kinds), text(inside), where, text("."),
        )
        AlertPage.Warnings -> listOf(text("Pass on every official warning for "), where, text("."))
        AlertPage.Quiet -> listOf(text("Let me sleep from "), AlertWord(quietHour(a.quietStartHour, units), AlertChoice.Quiet), text(" to "), AlertWord(quietHour(a.quietEndHour, units), AlertChoice.Quiet), text("."))
        AlertPage.Wind -> before + text("gusts reach ") + AlertWord(wind(a.windThresholdMph, units), AlertChoice.Wind) + text(".")
        AlertPage.Hot -> before + text("it reaches ") + AlertWord(degrees(a.heatThresholdF, units), AlertChoice.Heat) + text(".")
        AlertPage.Cold -> before + text("it falls to ") + AlertWord(degrees(a.coldThresholdF, units), AlertChoice.Cold) + text(".")
        AlertPage.Downpour -> {
            val amounts = listOfNotNull(
                AlertWord(amount(a.rainThresholdIn, ThresholdStops.ANY_RAIN, "rain", units), AlertChoice.Amount).takeIf { AlertType.RAIN in a.types },
                AlertWord(amount(a.snowThresholdIn, ThresholdStops.ANY_SNOW, "snow", units), AlertChoice.Amount).takeIf { AlertType.SNOW in a.types },
            )
            before + amounts.flatMapIndexed { i, word -> if (i == 0) listOf(word) else listOf(text(" or "), word) } + text(" in an hour.")
        }
        AlertPage.WithMe -> listOf(text("Keep watch "), AlertWord(if (settings.backgroundLocationEnabled) "wherever I go" else "where I last was", AlertChoice.Where), text(", too."))
    }
}

/** What stands under the name of [page] in the row of all eight. */
internal fun alertValue(page: AlertPage, settings: AppSettings, inForce: Int): String {
    val a = settings.alerts
    val units = settings.displayUnits
    if (!a.enabled || !page.isOn(settings)) return "Off"
    return when (page) {
        AlertPage.Rain -> "${a.radarLeadMinutes} min"
        AlertPage.Warnings -> if (inForce > 0) "$inForce now" else "Every one"
        AlertPage.Quiet -> quietHour(a.quietStartHour, units)
        AlertPage.Wind -> wind(a.windThresholdMph, units)
        AlertPage.Hot -> degrees(a.heatThresholdF, units)
        AlertPage.Cold -> degrees(a.coldThresholdF, units)
        AlertPage.Downpour -> if (AlertType.RAIN in a.types) amount(a.rainThresholdIn, ThresholdStops.ANY_RAIN, "rain", units).substringBefore(" of") else "Snow"
        AlertPage.WithMe -> if (settings.backgroundLocationEnabled) "Always" else "Last seen"
    }
}

/** The line over the sentence: whether anything can be sent at all, and when it was looked last. */
internal fun alertState(page: AlertPage, settings: AppSettings, blocked: Boolean, hereWorks: Boolean, checkedAt: Long, now: Long): String {
    val a = settings.alerts
    val units = settings.displayUnits
    val isWatching = settings.places.any { it.id in a.enabledPlaceIds } || a.currentLocationEnabled && hereWorks
    return when {
        blocked || !a.enabled -> "Nothing will be sent"
        !isWatching -> if (a.currentLocationEnabled) "Nothing will be sent until your position is known" else "Nothing will be sent, no place is chosen"
        a.types.isEmpty() -> "Nothing will be sent, all are off"
        AlertRules.quietNow(a, now) -> if (a.quietStartHour == a.quietEndHour) "Quiet all day" else "Quiet until ${quietHour(a.quietEndHour, units)}"
        !page.isOn(settings) -> "This one is off. The others are on."
        checkedAt <= 0 -> "Alerts are on"
        else -> "Alerts are on. Last look ${units.timeOf(checkedAt)}"
    }
}

/** What the forecast holds for [page] in the days ahead, in one short line; null where nothing is known. */
internal fun alertAhead(page: AlertPage, forecast: Forecast?, units: DisplayUnits, now: Long): String? {
    forecast ?: return null
    val hours = forecast.hours.filter { it.timeMillis in now - HOUR..now + 24 * HOUR }
    fun day(time: Long) = plumeTime(time, forecast.timeZone, "EEEE").let { if (it == plumeTime(now, forecast.timeZone, "EEEE")) "today" else "on $it" }
    val ahead = forecast.hours.filter { it.timeMillis >= now - HOUR && it.tempF != null }
    return when (page) {
        AlertPage.Wind -> {
            val gusts = hours.mapNotNull { h -> (h.gustMph ?: h.windMph)?.let { h.timeMillis to it } }
            val first = gusts.firstOrNull() ?: return null
            val most = gusts.maxBy { it.second }
            val calm = "Gusts of ${wind(first.second, units)} now"
            if (units.toWind(most.second).roundToInt() > units.toWind(first.second).roundToInt() + 1) "$calm, ${wind(most.second, units)} at ${units.hourText(most.first, forecast.timeZone)}." else "$calm, then less."
        }
        AlertPage.Hot -> ahead.maxByOrNull { it.tempF!! }?.let { "The warmest ahead is ${degrees(it.tempF, units)}, ${day(it.timeMillis)}." }
        AlertPage.Cold -> ahead.minByOrNull { it.tempF!! }?.let { "The coldest ahead is ${degrees(it.tempF, units)}, ${day(it.timeMillis)}." }
        AlertPage.Quiet -> "Severe warnings still come through."
        else -> null
    }
}

private const val HOUR = 3_600_000L
