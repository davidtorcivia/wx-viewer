package zone.disinfo.wx.ui.city

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.AirReport
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.Forecast
import zone.disinfo.wx.data.OfficialAlert
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.PrecipTypeHour
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.WeatherDay
import zone.disinfo.wx.data.WeatherHour
import zone.disinfo.wx.ui.observationRow
import zone.disinfo.wx.ui.PrecipPeriod
import zone.disinfo.wx.ui.precipPeriods
import zone.disinfo.wx.ui.severityRank
import zone.disinfo.wx.ui.webMoonPhase

private const val HOUR = 3_600_000L
private const val HOURS = 48
private const val DAYS = 10
/** An older measurement is not "now". */
private const val OLD = 90 * 60_000L
/** So many missing hours are bridged. */
private const val BRIDGE = 3
/** Letters in the line of a warning. */
private const val LINE = 38

/**
 * What the press and the words are made of: one hour of the axis. [told] null: the forecast says nothing about it. [turns]: the minute at which its weather
 * began, where the radar knows it better than the hour.
 */
internal class StoryHour(val at: Int, val time: Long, val told: WeatherHour?, val sky: HourSky, val night: Boolean, val turns: Long? = null)

/**
 * The story of the page. Without a [forecast] it is that of a place whose weather nobody knows yet: a sky for the picture, a name, and no word more.
 *
 * Hour 0 is the whole hour that runs, whatever minute it is, so that every stop is a whole hour of the press ([Hours.gone] tells it the minute). What it says
 * is of now: the observation goes before the forecast, and of rain the radar before both ([RadarHours]).
 * Hours are counted, never read off a clock, so the change to summer time neither loses nor doubles one.
 */
internal fun pageStory(
    place: Place,
    forecast: Forecast?,
    nowcast: RainNowcast?,
    warnings: List<OfficialAlert>,
    units: DisplayUnits,
    now: Long,
    airReport: AirReport? = null,
    precipTypes: List<PrecipTypeHour> = emptyList(),
): PageStory {
    val placeZone = forecast?.let { runCatching { ZoneId.of(it.timeZone) }.getOrNull() }
    val zone = placeZone ?: ZoneId.systemDefault()
    val origin = now - Math.floorMod(now, HOUR)
    val start = Instant.ofEpochMilli(origin).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun hourOf(time: Long) = ((time - origin).toDouble() / HOUR).roundToInt()
    fun noon(day: LocalDate) = hourOf(day.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli())

    // The axis.
    val rows = forecast?.hours.orEmpty().associateBy { hourOf(it.timeMillis) }.filterKeys { it in 0 until HOURS }
    val told = RadarHours.of(List((rows.keys.maxOrNull() ?: 0) + 1) { i -> if (i == 0) present(rows[0], forecast, now) else rows[i]?.takeIf(::says) }, nowcast.takeIf { forecast != null }, forecast?.storm, origin, now)
    val daily = forecast?.days.orEmpty().mapNotNull { d -> runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { it to d } }
        .filter { (day) -> !day.isBefore(today) && day.isBefore(today.plusDays(DAYS.toLong())) }.sortedBy { it.first }
    val clock = start.toLocalTime().toSecondOfDay() / 3600.0
    val gone = (now - origin).toDouble() / HOUR
    val sunsFromYesterday = SunDays.of(place.lat, place.lon, origin, clock, DAYS + 2, first = -1)
    val yesterdaySun = sunsFromYesterday.first()
    val suns = sunsFromYesterday.drop(1)
    fun night(i: Int): Boolean {
        val c = (i + clock) % 24 + if (i == 0) gone else 0.0
        return suns[((i + clock) / 24).toInt().coerceIn(suns.indices)].run { !seen || near(c) < sunrise || near(c) >= sunset }
    }

    // The sky over it.
    val last = told.hours.lastIndex
    val nights = List(last + 1, ::night)
    val air = airReport?.air
    val baseHaze = if (air != null && air.aqi >= 75) {
        ((air.aqi - 70.0) / 130.0).coerceIn(0.0, 1.0) * if (air.fineParticles) 1.0 else 0.55
    } else 0.0
    val near = bridged(SkyRule.hours(told.hours, nights, told.seen)).mapIndexed { i, sky ->
        if (sky == null || baseHaze <= 0.0 || i >= 12) sky
        else {
            val haze = baseHaze * (1.0 - i / 12.0)
            if (i < 6 && air != null && air.fineParticles && air.aqi >= 151 && sky.weather in DRY_SKY) {
                HourSky(Weather.Smoke, ((air.aqi - 120.0) / 130.0).coerceIn(0.35, 1.0), sky.wind, sky.temperature, haze)
            } else {
                HourSky(sky.weather, sky.amount, sky.wind, sky.temperature, haze)
            }
        }
    }
    val end = maxOf(last, daily.lastOrNull()?.let { noon(it.first) + 11 } ?: 0)
    // Of a day that the hours speak of only in part, its own sums are the sky of the rest.
    val whole = Instant.ofEpochMilli(origin + last * HOUR).atZone(zone).toLocalDate()
    val (begun, later) = daily.partition { it.first <= whole }
    val skies = begun.associate { (day, d) -> day to SkyRule.day(d) } + later.map { it.first }.zip(SkyRule.days(later.map { it.second }, SkyRule.deep(told.hours).lastOrNull() ?: 0.0))
    val all = (0..end).map { i ->
        val time = origin + i * HOUR
        val sky = near.getOrNull(i) ?: skies[Instant.ofEpochMilli(time).atZone(zone).toLocalDate()] ?: SkyRule.UNKNOWN
        StoryHour(i, time, told.hours.getOrNull(i), sky, night(i), told.turns[i])
    }

    // One day by itself: from dawn to night, and of today what is left of it with the night that follows.
    val moons = SunDays.moons(place, origin, clock, suns)
    fun from(day: LocalDate) = if (day == today) 0 else (noon(day) - 12 + PageDay.DAWN).coerceIn(0, end)
    fun alone(day: LocalDate): Hours {
        val until = noon(day) + if (day == today) 18 else 10
        val many = ChronoUnit.DAYS.between(today, day).toInt()
        val skies = all.subList(from(day), until.coerceIn(from(day) + 1, end + 1)).map { it.sky }
        return if (day == today) Hours.of(clock, skies, suns, moons, gone, day.dayOfYear) else Hours.of(PageDay.DAWN.toDouble(), skies, suns.drop(many), moons.drop(many), 0.0, day.dayOfYear)
    }

    // The words.
    val hours = all.take(last + 1)
    // From yesterday on: in the far north its sun can set after midnight, and until then it is the next one that does.
    val turns = sunsFromYesterday.flatMapIndexed { i, sun ->
        if (!sun.seen || !sun.ends) emptyList()
        else listOf(sun.sunrise to true, sun.sunset to false).map { (c, rises) -> SunTurn(((origin + (c + 24 * (i - 1) - clock) * HOUR) / 60_000).roundToLong() * 60_000, rises) }
    }
    val words = PageWords(hours, turns, units, zone, now, told.shower)
    val dayWords = DayWords(words, hours, zone, units)
    val warning = warning(warnings, now, zone, words)
    val chances = forecast?.let(::precipPeriods).orEmpty()
    fun part(of: PrecipPeriod) = if (now in of.startMillis until of.endMillis || of.date == today) if (of.night) "tonight" else "today" else PageWords.name(of.date) + if (of.night) " night" else ""
    fun almanacFor(dayDate: LocalDate, timeMillis: Long): String? {
        if (forecast == null) return null
        val idx = ChronoUnit.DAYS.between(today, dayDate).toInt()
        val sun = suns.getOrNull(idx) ?: return null
        val prev = if (idx == 0) yesterdaySun else suns.getOrNull(idx - 1)
        val daylight = when {
            !sun.seen -> "Polar night"
            !sun.ends -> "24h daylight"
            else -> {
                val mins = ((sun.sunset - sun.sunrise) * 60.0).roundToInt().coerceAtLeast(0)
                val delta = prev?.takeIf { it.seen && it.ends }?.let { p ->
                    val d = mins - ((p.sunset - p.sunrise) * 60.0).roundToInt()
                    if (d == 0) "" else " (${if (d > 0) "+" else ""}${d}m)"
                }.orEmpty()
                "${mins / 60}h ${mins % 60}m daylight$delta"
            }
        }
        val moon = webMoonPhase(timeMillis)
        val pct = (moon.illumination * 100.0).roundToInt()
        return "$daylight · ${moon.name} $pct%"
    }
    return PageStory(
        pageName(place),
        Hours.of(clock, all.map { it.sky }, suns, moons, gone, start.dayOfYear),
        zone,
        hours.map { h ->
            val at = Instant.ofEpochMilli(h.time).atZone(zone)
            val before = at.minusHours(1)
            val moment = if (h.at == 0) now else h.time
            val day = PageWords.name(at.toLocalDate())
            val number = h.told?.tempF?.let { units.toTemp(it).roundToInt() }
            val label = words.label(h.time)
            // In autumn one hour comes twice.
            val again = "$label${if (before.hour == at.hour) " again" else ""}"
            val date = PageWords.date(at.toLocalDate()).let { if (h.at == 0) "$day, $it" else "$day, $it, $again" }
            val said = words.hour(h.at)
            val then = hours.drop(h.at + 1).takeWhile { it.told != null }.firstOrNull { it.sky.weather != h.sky.weather }
            val sun = turns.firstOrNull { it.time > moment }?.takeIf { it.time - moment < 24 * HOUR }
            PageHour(
                h.at, h.time, if (h.at == 0) "Now" else label, at.hour, if (h.at > 0 && before.toLocalDate() != at.toLocalDate()) PageWords.short(at.toLocalDate()) else null, date, said.headline, said.line, number,
                listOfNotNull(at.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US), PageWords.date(at.toLocalDate()), words.label(moment), number?.let { "$it°" }).joinToString(", "),
                PageFacts.hour(
                    h,
                    chances.find { h.time >= it.startMillis && h.time < it.endMillis }?.takeUnless { words.fallsSoon(h.at) }?.let { it to part(it) },
                    then?.let { it to words.clock(it.turns ?: it.time) },
                    sun?.let { it to words.clock(it.time) },
                    units,
                    air = airReport,
                    showAir = h.at < 6,
                ),
                PageSpoken.of(if (h.at == 0) "Now" else "$day, $again", number?.let { "$it°" }, listOfNotNull(warning?.says?.takeIf { h.at == 0 }, said.headline.joinToString(" "), said.line)),
                almanac = almanacFor(at.toLocalDate(), moment),
                rainRibbon = if (h.at == 0) told.ribbon else null,
            )
        },
        daily.mapIndexed { i, (day, d) ->
            val next = daily.getOrNull(i + 1)?.takeIf { it.first == day.plusDays(1) }?.second
            val full = PageWords.name(day)
            val name = if (day == today) "Today" else if (day.isBefore(today.plusDays(7))) full else "Next $full"
            // Late in the day the forecast has no more low, or no more high, for today: then its hours say it, to the end of the coming night.
            val rest = if (day != today) emptyList() else hours.filter { Instant.ofEpochMilli(it.time).atZone(zone).run { toLocalDate() == today || toLocalDate() == today.plusDays(1) && hour < 8 } }.mapNotNull { it.told?.tempF }
            val high = (d.highF ?: rest.maxOrNull())?.let { units.toTemp(it).roundToInt() }
            val low = (d.lowF ?: rest.minOrNull())?.let { units.toTemp(it).roundToInt() }
            val falls = dayWords.falls(day, d, next)
            val says = dayWords.says(day, d, next)
            val said = dayWords.page(name, d, next)
            val dayNoon = day.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli()
            PageDay(
                noon(day), day, name, PageWords.short(day), high, low, says,
                said.headline, said.line, "$name, ${PageWords.date(day)}", PageFacts.day(d, says, chances.find { it.night && it.date == day }, units),
                PageSpoken.of("$name, ${PageWords.date(day)}", high?.let { "high $it°" }, listOfNotNull(said.headline.dropLast(1).joinToString(" "), said.line)), dayRain(d).takeIf { falls !== DayFall.DRY },
                alone(day), from(day),
                almanac = almanacFor(day, dayNoon),
            )
        },
        warning,
        TenDaysHead.of(today, daily.mapIndexed { i, (day, d) -> day to dayWords.falls(day, d, daily.getOrNull(i + 1)?.takeIf { it.first == day.plusDays(1) }?.second) }),
        tenDaysContext = tenDaysTrend(daily, today, units),
        modelSplit = modelSplitCue(hours, precipTypes, units, now),
        isZoneTold = placeZone != null && forecast.isZoneTold,
    )
}

private val DRY_SKY = setOf(Weather.Clear, Weather.Few, Weather.Overcast)

private fun tenDaysTrend(daily: List<Pair<LocalDate, WeatherDay>>, today: LocalDate, units: DisplayUnits): String? {
    val withHigh = daily.mapNotNull { (date, d) -> d.highF?.let { date to units.toTemp(it).roundToInt() } }
    if (withHigh.size < 3) return null
    val first = withHigh.first().second
    val peak = withHigh.maxBy { it.second }
    val trough = withHigh.minBy { it.second }
    val lows = daily.mapNotNull { (_, d) -> d.lowF?.let { units.toTemp(it).roundToInt() } }
    val minSpread = if (units.temperatureUnit == zone.disinfo.wx.data.TemperatureUnit.C) 5 else 9
    fun whenDay(d: LocalDate): String = when {
        d == today -> "today"
        d == today.plusDays(1) -> "tomorrow"
        d.isBefore(today.plusDays(7)) -> PageWords.name(d)
        else -> PageWords.date(d)
    }
    return when {
        peak.second - first >= minSpread && peak.first != withHigh.first().first ->
            "Warming from $first° to ${peak.second}° by ${whenDay(peak.first)}"
        first - trough.second >= minSpread && trough.first != withHigh.first().first ->
            "Cooling from $first° to ${trough.second}° by ${whenDay(trough.first)}"
        peak.second - trough.second >= minSpread ->
            "Highs from ${trough.second}° (${whenDay(trough.first)}) to ${peak.second}° (${whenDay(peak.first)})"
        else -> {
            val avgHigh = withHigh.map { it.second }.average().roundToInt()
            val avgLow = lows.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
            if (avgLow != null) "Steady highs near $avgHigh° · nights near $avgLow°" else "Steady highs near $avgHigh°"
        }
    }
}

private fun modelSplitCue(hours: List<StoryHour>, precipTypes: List<PrecipTypeHour>, units: DisplayUnits, now: Long): String? {
    val window = now..(now + 36 * HOUR)
    val kinds = precipTypes.filter { it.timeMillis in window }.mapNotNull { it.kind }.toSet()
    val hasRain = "rain" in kinds
    val hasFrozen = "snow" in kinds || "ip" in kinds || "zr" in kinds
    if (hasRain && hasFrozen) return "Models split on rain/snow changeover"
    val widest = hours.take(36).mapNotNull { h ->
        h.told?.tempSpread?.takeIf { it.p10 != null && it.p90 != null }?.let { it.p90!! - it.p10!! }
    }.maxOrNull() ?: return null
    if (widest < 12.0) return null
    val shown = if (units.temperatureUnit == zone.disinfo.wx.data.TemperatureUnit.C) (widest * 5.0 / 9.0).roundToInt() else widest.roundToInt()
    return "Models diverge by ${shown}° ahead"
}

/** Now: what was measured goes before what was expected, as long as it is of this hour; a value that nobody measured stays that of the forecast. No station measures how likely thunder is. */
private fun present(row: WeatherHour?, forecast: Forecast?, now: Long): WeatherHour? {
    val fresh = forecast?.observation?.takeIf { now - it.timeMillis < OLD }
    return (if (fresh == null) row else observationRow(forecast.copy(hours = listOfNotNull(row)), now)?.let { it.copy(thunder = it.thunder ?: row?.thunder) })?.takeIf(::says)
}

/** Whether an hour says anything of what the page speaks of. */
private fun says(h: WeatherHour) = listOf(h.tempF, h.cloud, h.precipIn, h.windMph, h.reflectivityDbz).any { it != null }

/** An hour or a few that are missing between two that are told do not open the sky: it stays as it was. They get no words for it. */
private fun bridged(sky: List<HourSky?>): List<HourSky?> {
    val out = sky.toMutableList()
    for (i in 1 until sky.size) if (sky[i] == null && (i..minOf(i + BRIDGE, sky.lastIndex)).any { sky[it] != null }) out[i] = out[i - 1]
    return out
}

/** As it stands at the top: "Boston", and "Here" where the phone is. */
internal fun pageName(place: Place): String = if (place.isCurrent) "Here" else place.name.substringBefore(',')

private fun warning(warnings: List<OfficialAlert>, now: Long, zone: ZoneId, words: PageWords): PageWarning? {
    val inForce = warnings.filter { it.expiresAt == null || it.expiresAt > now }
    val worst = inForce.minByOrNull(::severityRank) ?: return null
    fun day(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    val title = worst.title.substringBefore(" issued ").trim()
    val until = worst.expiresAt?.let { end -> " until " + (if (day(end) == day(now)) "" else day(end).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US) + " ") + words.label(end) }.orEmpty()
    // One line on the narrowest phone; the page of Alerts has the rest.
    return PageWarning(if (title.length + until.length <= LINE) title + until else title, inForce.size, title)
}
