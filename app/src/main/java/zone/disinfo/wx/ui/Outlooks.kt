package zone.disinfo.wx.ui

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.*
import zone.disinfo.wx.data.*

/** Wording for the server's odds, hazards and storm, matching the web overview's rules. */

/** No chance is good to a point, and none is certain. */
internal fun near5(percent: Double): Int = 5 * (percent / 5).roundToInt()

internal fun chanceText(chance: Double): String {
    val near = near5(chance * 100)
    return if (near >= 100) "Over 95%" else if (near <= 0) "Under 5%" else "$near%"
}

/** The first time a rising chance already reads what it ends at: "60% by then" is true then. */
private fun settledAt(odds: PrecipitationOdds, row: AmountChance): Long =
    odds.timesMillis[row.by.indexOfFirst { near5(it * 100) >= near5(row.final * 100) }]

internal class PlaceClock(zone: String, val now: Long, val units: DisplayUnits) {
    val zoneName = zone
    private val zone = runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.of("UTC"))

    private fun at(time: Long): ZonedDateTime = Instant.ofEpochMilli(time).atZone(zone)

    fun daysAhead(time: Long): Long =
        ChronoUnit.DAYS.between(at(now).toLocalDate(), at(time).toLocalDate())

    fun weekday(time: Long, short: Boolean = false): String =
        clock(time, zoneName, if (short) "EEE" else "EEEE")

    fun hour(time: Long): String = units.hourText(time, zoneName)

    private fun spell(time: Long): Pair<Long, String> {
        val hour = at(time).hour
        // Small hours belong to the evening before.
        if (hour < 5) return time - 6 * WX_HOUR to "night"
        return time to if (hour < 12) "morning" else if (hour < 17) "afternoon" else if (hour < 21) "evening" else "night"
    }

    /** "Thursday night", "tonight", "tomorrow morning". */
    fun part(time: Long): String {
        val (day, name) = spell(time)
        return when (at(day).toLocalDate()) {
            at(spell(now).first).toLocalDate() -> if (name == "night") "tonight" else "this $name"
            at(spell(now).first).toLocalDate().plusDays(1) -> "tomorrow $name"
            else -> "${weekday(day)} $name"
        }
    }

    fun moment(time: Long): String =
        if (time - now < 24 * WX_HOUR) hour(time) else "${weekday(time, true)} ${hour(time)}"

    fun window(start: Long, end: Long): String =
        when {
            start <= now -> "by ${moment(end)}"
            daysAhead(start) == daysAhead(end - 1) -> "${weekday(start, true)} ${hour(start)} to ${hour(end)}"
            else -> "${weekday(start, true)} ${hour(start)} to ${weekday(end, true)} ${hour(end)}"
        }
}

/** 1" / 25 mm of rain, 6" / 15 cm of snow. */
internal fun amountText(inches: Double, snow: Boolean, units: DisplayUnits): String {
    fun trim(value: Double) = if (value == floor(value)) value.toInt().toString() else value.toString()
    if (units.precipitationUnit != PrecipitationUnit.MM) return "${trim(inches)}\""
    if (snow) return "${(inches * 2.54).roundToInt()} cm"
    val mm = inches * 25.4
    return if (inches < .2) "${trim((mm * 10).roundToInt() / 10.0)} mm" else "${mm.roundToInt()} mm"
}

internal data class OddsPick(val text: String, val snow: Boolean)

/**
 * The one amount worth saying: the largest with an even chance or better, else the smallest with one
 * in five. Snow comes before rain, and rain only from a quarter inch.
 */
internal fun pickOdds(odds: PrecipitationOdds?, clock: PlaceClock): OddsPick? {
    odds ?: return null
    for ((part, snow) in listOf(odds.snow to true, odds.rain to false)) {
        val rows = part?.chances.orEmpty().filter { it.inches >= if (snow) 1.0 else .25 }
        val pick =
            rows.lastOrNull { it.final >= .5 } ?: rows.firstOrNull { it.final >= .2 } ?: continue
        val by = settledAt(odds, pick)
        if (by <= clock.now) return null
        val kind = if (snow) "snow" else if (mayIncludeSnow(odds)) "rain and melted snow" else "rain"
        return OddsPick(
            "${chanceText(pick.final)} chance of at least ${amountText(pick.inches, snow, clock.units)} " +
                "of $kind by ${clock.part(by)}",
            snow,
        )
    }
    return null
}

internal fun mayIncludeSnow(odds: PrecipitationOdds): Boolean =
    (odds.snow?.chances?.firstOrNull { it.inches == 1.0 }?.final ?: 0.0) >= .1

internal data class OddsRow(val amount: String, val chance: String, val by: String, val curve: List<Double>)

internal data class OddsBlock(
    val name: String,
    val snow: Boolean,
    val best: String,
    val range: String,
    val rows: List<OddsRow>,
)

internal fun oddsBlocks(odds: PrecipitationOdds?, clock: PlaceClock): List<OddsBlock> {
    // A forecast saved long ago has little left to say.
    if (odds == null || odds.endMillis <= clock.now + 6 * WX_HOUR) return emptyList()
    val units = clock.units
    return listOf(odds.snow to true, odds.rain to false).mapNotNull { (part, snow) ->
        part ?: return@mapNotNull null
        val least = if (snow) 1.0 else .1
        if ((part.chances.firstOrNull { it.inches == least }?.final ?: 0.0) < .1) return@mapNotNull null
        fun say(inches: Double) =
            if (inches < if (snow) .1 else .01) "none" else units.precip(inches, snow)
        val low = say(part.lowIn)
        OddsBlock(
            name = if (snow) "Snow" else if (mayIncludeSnow(odds)) "Rain and melted snow" else "Rain",
            snow = snow,
            best = say(part.middleIn).replaceFirstChar { it.uppercase() },
            range = "8 in 10 chance of ${if (low == "none") "up to" else "$low to"} ${say(part.highIn)}",
            rows =
                part.chances
                    .filter { it.inches <= least || it.final >= .03 }
                    .map {
                        OddsRow(
                            "${amountText(it.inches, snow, units)} or more",
                            chanceText(it.final),
                            if (it.final >= .1) "by ${clock.moment(settledAt(odds, it))}" else "",
                            it.by,
                        )
                    },
        )
    }
}

internal data class HazardLine(val value: String, val time: String, val elevated: Boolean = false)

internal data class HazardGroup(val name: String, val lines: List<HazardLine>)

/** Only what is worth a mention; an empty list means nothing stood out, not that nothing can happen. */
internal fun hazardGroups(forecast: Forecast, clock: PlaceClock): List<HazardGroup> {
    val hazards = forecast.hazards
    val now = clock.now
    val metric = clock.units.precipitationUnit == PrecipitationUnit.MM
    val near = if (metric) "within 40 km" else "within 25 miles"
    val result = mutableListOf<HazardGroup>()
    fun add(name: String, windows: List<ChanceWindow>) {
        val lines =
            windows
                .filter { it.endMillis > now }
                .map {
                    HazardLine(chanceText(it.chance), clock.window(it.startMillis, it.endMillis), it.elevated)
                }
        if (lines.isNotEmpty()) result += HazardGroup(name, lines)
    }
    if (hazards != null) {
        val thunder =
            hazards.thunder
                .filter {
                    near5(it.chance * 100) >= 10 && it.endMillis > now && it.startMillis < now + 48 * WX_HOUR
                }
                .sortedWith(compareByDescending<ChanceWindow> { near5(it.chance * 100) }.thenBy { it.startMillis })
                .take(3)
                .sortedBy { it.startMillis }
        add("Thunderstorms", thunder)
        add("Hail ${if (metric) "25 mm" else "1\""} or larger, $near", hazards.hail)
        add("Damaging wind, $near", hazards.damagingWind)
    }
    val today = weatherDate(now, clock.zoneName)
    var before = hazards?.highBeforeF
    val freezes = mutableListOf<HazardLine>()
    for (day in forecast.days.sortedBy { it.date }) {
        val warm = max(day.highF ?: -99.0, before ?: -99.0)
        before = day.highF
        // 5 AM of the morning the low belongs to. A freeze is news only where days thaw.
        val morning = weatherDayTime(day, clock.zoneName) - 7 * WX_HOUR
        val chance = (day.freezeChance ?: continue) / 100
        if (chance < .05 || warm < 40 || weatherDate(morning, clock.zoneName) < today) continue
        if (morning + 4 * WX_HOUR < now) continue
        val night = if (morning < now) "this morning" else clock.part(morning - 4 * WX_HOUR)
        if (freezes.size < 2) freezes += HazardLine(chanceText(chance), night)
    }
    if (freezes.isNotEmpty()) result += HazardGroup("Freeze", freezes)
    if (hazards != null) {
        for ((mph, pick) in listOf<Pair<Double, (GustOdds) -> Double?>>(40.0 to { it.over40 }, 50.0 to { it.over50 }))
            add(
                "Gusts over ${wind(mph, clock.units)}",
                hazards.gusts.mapNotNull { odds ->
                    pick(odds)?.takeIf { it >= .05 }?.let {
                        ChanceWindow(odds.startMillis, odds.startMillis + 24 * WX_HOUR, it)
                    }
                },
            )
        val ice = hazards.ice.filter { it.endMillis > now }.sortedBy { it.startMillis }
        val possible = ice.any { it.chance >= .2 }
        val spells = mutableListOf<ChanceWindow>()
        for (window in ice) {
            if (possible && window.chance < .2) continue
            val last = spells.lastOrNull()
            if (last?.endMillis == window.startMillis)
                spells[spells.lastIndex] = last.copy(endMillis = window.endMillis)
            else spells += window
        }
        if (spells.isNotEmpty())
            result +=
                HazardGroup(
                    "Ice (NOAA)",
                    spells.take(2).map {
                        HazardLine(
                            if (possible) "Possible" else "Slight chance",
                            clock.window(it.startMillis, it.endMillis),
                        )
                    },
                )
        hazards.turnsToSnowAt?.takeIf { it > now }?.let {
            result += HazardGroup("Rain turning to snow", listOf(HazardLine("Possible", "around ${clock.part(it)}")))
        }
    }
    return result
}

internal data class StormFact(val label: String, val value: String, val detail: String? = null)

/** Radar knows a storm's rain to about a twentieth of an inch, so say no more than that. */
private fun stormRain(inches: Double, units: DisplayUnits, orNone: Boolean = false): String {
    val metric = units.precipitationUnit == PrecipitationUnit.MM
    if (inches < if (orNone) .05 else .1)
        return if (orNone) { if (metric) "0 mm" else "0\"" } else if (metric) "<3 mm" else "<0.1\""
    if (metric) return "${(inches * 25.4).roundToInt()} mm"
    val step = if (inches < .525) .05 else .1
    val shown = (inches / step).roundToInt() * step
    return String.format(java.util.Locale.US, "%.2f", shown).trimEnd('0').trimEnd('.') + "\""
}

internal fun stormFacts(storm: Storm?, clock: PlaceClock): List<StormFact> {
    val now = clock.now
    if (storm == null || now - storm.timeMillis > 4 * WX_HOUR) return emptyList()
    val units = clock.units
    fun flakes(range: ValueRange): String {
        fun say(inches: Double) =
            if (units.precipitationUnit == PrecipitationUnit.MM) "${(inches * 2.54).roundToInt()} cm"
            else "${inches.roundToInt()}\""
        return if (range.low > 0) "${say(range.low)} to ${say(range.high)}" else "Up to ${say(range.high)}"
    }
    fun window(from: Long, by: Long): String? =
        when {
            by <= now -> null
            by - now >= 48 * WX_HOUR -> if (from > now) "After ${clock.moment(from)}" else null
            from <= now -> "By ${clock.moment(by)}"
            by - from < 13 * WX_HOUR ->
                if (by - now < 24 * WX_HOUR) "${clock.hour(from)} to ${clock.hour(by)}"
                else if (clock.daysAhead(from) == clock.daysAhead(by))
                    "${clock.weekday(from, true)} ${clock.hour(from)} to ${clock.hour(by)}"
                else "${clock.moment(from)} to ${clock.weekday(by, true)} ${clock.hour(by)}"
            clock.part(from) == clock.part(by) -> clock.part(from).replaceFirstChar { it.uppercase() }
            else -> "${clock.part(from).replaceFirstChar { it.uppercase() }} to ${clock.part(by)}"
        }
    val rainName = if (storm.snowTotal != null && !storm.mostlySnow) "Rain and melted snow" else null
    val asOf = "as of ${clock.hour(storm.timeMillis)}"
    return buildList {
        if (storm.state == StormState.OVER) {
            if (!storm.mostlySnow) add(StormFact(rainName?.let { "$it fell" } ?: "Rain that fell", stormRain(storm.soFarIn, units)))
            storm.snowSoFar?.let { add(StormFact("Snow that fell", flakes(it))) }
            return@buildList
        }
        if (storm.state == StormState.SOON && storm.startsFrom != null && storm.startsBy != null)
            window(storm.startsFrom, storm.startsBy)?.let { add(StormFact("Starts", it)) }
        if (storm.state == StormState.ON && !storm.mostlySnow)
            add(StormFact(rainName?.let { "$it so far" } ?: "Rain so far", stormRain(storm.soFarIn, units), asOf))
        if (!storm.mostlySnow)
            add(
                StormFact(
                    "Still to come",
                    stormRain(storm.toComeIn, units),
                    if (storm.toComeIn < .05)
                        storm.toComeHighIn.takeIf { it >= .1 }?.let { "up to ${stormRain(it, units)}" }
                    else "${stormRain(storm.toComeLowIn, units, true)} to ${stormRain(storm.toComeHighIn, units)}",
                )
            )
        if (storm.state == StormState.ON)
            storm.snowSoFar?.let { add(StormFact("Snow so far", flakes(it), asOf)) }
        storm.snowTotal?.let { add(StormFact("Snow in all", flakes(it))) }
        if (!storm.mostlySnow) {
            val peak = storm.heaviestAt
            val nowHeavy = storm.heaviestNow || storm.state == StormState.ON && peak != null && peak <= now
            val say = if (nowHeavy) "Now" else peak?.takeIf { it > now }?.let { window(it, it + 3 * WX_HOUR) }
            say?.let { add(StormFact("Heaviest", it)) }
        }
        if (storm.endsFrom != null && storm.endsBy != null)
            window(storm.endsFrom, storm.endsBy)?.let { add(StormFact("Ends", it)) }
    }
}

internal data class LightningLine(val title: String, val detail: String)

/** Null when the nearest strike is over 30 miles off or the news is over 15 minutes old. */
internal fun lightningLine(strike: Lightning?, units: DisplayUnits, now: Long): LightningLine? {
    val km = strike?.km ?: return null
    if (km > 48.3 || now - strike.timeMillis > 15 * 60_000L) return null
    val metric = units.precipitationUnit == PrecipitationUnit.MM
    val unit = if (metric) "km" else "mi"
    val far = (if (metric) km else km / 1.609344).roundToInt()
    val chances =
        listOf(strike.chance30 to "30 min", strike.chance60 to "1 h")
            .filter { it.first >= 10 }
            .joinToString(", ") { (p, span) -> "${min(95, near5(p))}% in $span" }
    return LightningLine(
        if (far < 1) "Lightning within 1 $unit" else "Lightning $far $unit ${direction(strike.bearing)}".trim(),
        listOf(
                if (!strike.recent) "in the last 30 min" else if (strike.approaching) "moving this way" else "",
                if (chances.isBlank()) "" else "chance within ${if (metric) "15 km" else "10 miles"}: $chances",
            )
            .filter { it.isNotBlank() }
            .joinToString("; "),
    )
}

/** What one visit saw of a day, kept to say later what changed. */
internal data class SeenDay(val highF: Double?, val lowF: Double?, val rainIn: Double?, val snowIn: Double?, val snowy: Boolean)

internal data class SeenForecast(val at: Long, val days: Map<String, SeenDay>)

private const val SEEN_EVERY = 3 * WX_HOUR
private const val SEEN_FOR = 48 * WX_HOUR

private fun WeatherDay.seen() =
    SeenDay(highF, lowF, precipIn, snowIn, (snowIn ?: 0.0) >= .1 && (precipType == null || precipType == "snow"))

internal fun rememberVisit(seen: List<SeenForecast>, forecast: Forecast, now: Long): List<SeenForecast> {
    val kept = seen.filter { it.at <= now && now - it.at < SEEN_FOR }
    if (forecast.days.isEmpty() || kept.any { now - it.at < SEEN_EVERY }) return kept
    return kept + SeenForecast(now, forecast.days.associate { it.date to it.seen() })
}

/** The one change that matters most since a visit three hours ago or more: "Saturday's snow is up to 5.6" from 3.4"". */
internal fun changeSince(seen: List<SeenForecast>, forecast: Forecast, clock: PlaceClock): String? {
    val now = clock.now
    val old = seen.lastOrNull { now - it.at >= SEEN_EVERY && now - it.at < SEEN_FOR } ?: return null
    class Change(val weight: Double, val day: WeatherDay, val what: String, val from: Double, val to: Double)
    val changes = mutableListOf<Change>()
    // An inch of snow, a quarter inch of rain or six degrees each count as one; amounts by a third too.
    fun weigh(day: WeatherDay, what: String, from: Double?, to: Double?, least: Double, share: Double = 0.0) {
        if (from == null || to == null) return
        val by = abs(to - from)
        if (by >= least && by >= share * max(from, to)) changes += Change(by / least, day, what, from, to)
    }
    val today = weatherDate(now, clock.zoneName).toString()
    for (day in forecast.days) {
        val was = old.days[day.date] ?: continue
        if (day.date <= today) continue
        val current = day.seen()
        weigh(day, "snow", was.snowIn, current.snowIn, 1.0, 1 / 3.0)
        if (!current.snowy && !was.snowy) weigh(day, "rain", was.rainIn, current.rainIn, .25, 1 / 3.0)
        weigh(day, "high", was.highF, current.highF, 6.0)
        weigh(day, "low", was.lowF, current.lowF, 6.0)
    }
    val top = changes.maxByOrNull { it.weight } ?: return null
    fun say(value: Double) =
        if (top.what == "high" || top.what == "low") degrees(value, clock.units)
        else clock.units.precip(value, top.what == "snow")
    val time = weatherDayTime(top.day, clock.zoneName)
    val name = if (clock.daysAhead(time) <= 6) clock.weekday(time) else clock(time, clock.zoneName, "MMMM d")
    val back = clock.daysAhead(old.at)
    val visit = clock.hour(old.at) + if (back == -1L) " yesterday" else if (back < -1) " ${clock.weekday(old.at)}" else ""
    return "$name's ${top.what} is ${if (top.to > top.from) "up" else "down"} to ${say(top.to)} " +
        "from ${say(top.from)} when you looked at $visit"
}

internal fun airWord(aqi: Int): String =
    when {
        aqi <= 50 -> "Good"
        aqi <= 100 -> "Moderate"
        aqi <= 150 -> "Unhealthy for sensitive groups"
        aqi <= 200 -> "Unhealthy"
        aqi <= 300 -> "Very unhealthy"
        else -> "Hazardous"
    }

private val pollenWords = listOf("None", "Very low", "Low", "Moderate", "High", "Very high")

/** "Low" and what is in the air, or null without a reading for today. */
internal fun pollenToday(report: AirReport?, date: String): Pair<String, String>? {
    val day = report?.pollen?.firstOrNull { it.date == date } ?: return null
    val kinds = listOf("tree" to day.tree, "grass" to day.grass, "weed" to day.weed)
    val worst = kinds.mapNotNull { it.second }.maxOrNull() ?: return null
    val main =
        if (worst == 0) emptyList()
        else day.plants.take(2).ifEmpty { kinds.filter { it.second == worst }.map { it.first } }
    return (pollenWords.getOrNull(worst) ?: return null) to
        if (main.isEmpty()) "" else "Mostly ${main.joinToString(" and ").lowercase()}"
}
