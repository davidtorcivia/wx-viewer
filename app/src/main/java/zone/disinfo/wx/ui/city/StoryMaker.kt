package zone.disinfo.wx.ui.city

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import zone.disinfo.wx.city.press.HourSky
import zone.disinfo.wx.city.press.Hours
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.Forecast
import zone.disinfo.wx.data.OfficialAlert
import zone.disinfo.wx.data.Place
import zone.disinfo.wx.data.RainNowcast
import zone.disinfo.wx.data.WeatherDay
import zone.disinfo.wx.data.WeatherHour
import zone.disinfo.wx.ui.severityRank

private const val HOUR = 3_600_000L
private const val HOURS = 48
private const val DAYS = 10

/** What the press and the words are made of: one hour of the axis. [told] null: the forecast says nothing about it. */
internal class StoryHour(val at: Int, val time: Long, val told: WeatherHour?, val sky: HourSky, val night: Boolean)

/**
 * The story of the page. Without a [forecast] it is that of a place whose weather nobody knows yet: a sky for the picture, a name, and no word more.
 *
 * Hour 0 is the whole hour that runs, whatever minute it is, so that every stop is a whole hour of the press ([Hours.gone] tells it the minute).
 * Hours are counted, never read off a clock, so the change to summer time neither loses nor doubles one.
 */
internal fun pageStory(place: Place, forecast: Forecast?, nowcast: RainNowcast?, warnings: List<OfficialAlert>, units: DisplayUnits, now: Long): PageStory {
    val zone = forecast?.let { runCatching { ZoneId.of(it.timeZone) }.getOrNull() } ?: ZoneId.systemDefault()
    val origin = now - Math.floorMod(now, HOUR)
    val start = Instant.ofEpochMilli(origin).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun hourOf(time: Long) = ((time - origin).toDouble() / HOUR).roundToInt()
    fun noon(day: LocalDate) = hourOf(day.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli())

    val told = forecast?.hours.orEmpty().associateBy { hourOf(it.timeMillis) }
    val daily = forecast?.days.orEmpty().mapNotNull { d -> runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { it to d } }
        .filter { (day) -> !day.isBefore(today) && day.isBefore(today.plusDays(DAYS.toLong())) }.sortedBy { it.first }
    val clock = start.toLocalTime().toSecondOfDay() / 3600.0
    val suns = SunDays.of(place.lat, place.lon, origin, clock, DAYS + 1)
    val last = maxOf(told.keys.filter { it in 0 until HOURS }.maxOrNull() ?: 0, 0)
    val end = maxOf(last, daily.lastOrNull()?.let { noon(it.first) + 11 } ?: 0)
    val all = (0..end).map { i ->
        val time = origin + i * HOUR
        val hour = told[i]
        val sky = hour?.let { SkyRule.hour(it) } ?: daily.find { it.first == Instant.ofEpochMilli(time).atZone(zone).toLocalDate() }?.let { SkyRule.day(it.second) } ?: SkyRule.UNKNOWN
        val sun = suns[((i + clock) / 24).toInt().coerceIn(suns.indices)]
        val c = (i + clock) % 24
        StoryHour(i, time, hour, sky, !sun.seen || c < sun.sunrise || c >= sun.sunset)
    }
    val words = PageWords(all.take(last + 1), units, zone)
    return PageStory(
        pageName(place),
        Hours.of(clock, all.map { it.sky }, suns, gone = (now - origin).toDouble() / HOUR, day = start.dayOfYear),
        all.take(last + 1).map { h ->
            val at = Instant.ofEpochMilli(h.time).atZone(zone)
            val name = at.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
            val number = (if (h.at == 0) forecast?.observation?.tempF ?: h.told?.tempF else h.told?.tempF)?.let { units.toTemp(it).roundToInt() }
            val date = if (h.at == 0) null else "$name, ${words.clock(h.time)}"
            val said = words.hour(h.at)
            PageHour(
                h.at, h.time, if (h.at == 0) "Now" else words.clock(h.time), if (h.at > 0 && at.toLocalTime() == LocalTime.MIDNIGHT) name else null,
                date, said.headline, said.line, number,
                listOfNotNull(if (h.at == 0) "Now" else null, "$name ${words.clock(h.time)}", number?.let { "$it°" }).joinToString(", "),
                PageFacts.hour(h, units), spoken(date ?: "Now", number?.let { "$it degrees" }, said),
            )
        },
        daily.map { (day, d) -> pageDay(day, d, noon(day), day == today, words, units) },
        warning(warnings, now, zone, words),
    )
}

/** As it stands at the top: "Boston", and "Here" where the phone is. */
internal fun pageName(place: Place): String = if (place.isCurrent) "Here" else place.name.substringBefore(',')

private fun pageDay(day: LocalDate, d: WeatherDay, at: Int, isToday: Boolean, words: PageWords, units: DisplayUnits): PageDay {
    val name = if (isToday) "Today" else day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
    val high = d.highF?.let { units.toTemp(it).roundToInt() }
    val low = d.lowF?.let { units.toTemp(it).roundToInt() }
    val said = words.day(d)
    return PageDay(
        at, day, name, if (isToday) name else day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US), high, low, said.headline, said.line,
        listOfNotNull(name, high?.let { "$it°" }).joinToString(", "), PageFacts.day(d, units), spoken(name, high?.let { "high $it degrees" }, said),
    )
}

private fun spoken(whenIs: String, number: String?, said: PageWords.Said): String =
    listOfNotNull(listOfNotNull(whenIs, number).joinToString(", "), said.headline.joinToString(" ").ifEmpty { null }, said.line?.removeSuffix(".")).joinToString(". ").replace("°", " degrees") + "."

private fun warning(warnings: List<OfficialAlert>, now: Long, zone: ZoneId, words: PageWords): PageWarning? {
    val inForce = warnings.filter { it.expiresAt == null || it.expiresAt > now }
    val worst = inForce.minByOrNull(::severityRank) ?: return null
    fun day(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    val until = worst.expiresAt?.let { end -> " until " + (if (day(end) == day(now)) "" else day(end).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US) + " ") + words.clock(end) }
    return PageWarning(worst.title.substringBefore(" issued ") + until.orEmpty(), inForce.size)
}
