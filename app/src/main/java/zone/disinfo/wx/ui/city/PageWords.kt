package zone.disinfo.wx.ui.city

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import zone.disinfo.wx.city.press.Weather
import zone.disinfo.wx.data.ClockFormat
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.data.PrecipitationUnit
import zone.disinfo.wx.ui.feelsLike
import zone.disinfo.wx.ui.wetHour

/** A rise or a set of the sun. */
internal class SunTurn(val time: Long, val rises: Boolean)

/**
 * The headline and the small line of every hour, by rule, in the manner of the cities of the web page: what is, then what comes or how long it lasts; then
 * one small fact that the headline does not have.
 *
 * What the words say is read from the same [StoryHour.sky] that is printed; amounts, wind and temperature from what the forecast tells. "Until" is only said
 * of what holds in every hour until then, and nothing is said about hours nobody told. [now] is the minute of the first hour, [shower] a short one before the next.
 */
internal class PageWords(private val hours: List<StoryHour>, private val suns: List<SunTurn>, private val units: DisplayUnits, private val zone: ZoneId, private val now: Long, private val shower: RadarHours.Shower? = null) {
    class Said(val headline: List<String>, val line: String?)

    /** What falls: its family, and how much of it counts. */
    private class Fall(val name: String, val frozen: Boolean, val strength: Int)

    fun hour(i: Int): Said {
        val h = hours[i]
        if (h.told == null) return NOTHING
        val headline = (if (h.sky.weather in SkyRule.FALLS) wet(i) else dry(i)).filter { it.isNotEmpty() }
        return Said(headline, line(i, headline.joinToString(" ")))
    }

    // Something falls.

    private fun wet(i: Int): List<String> {
        val end = endOf(i) { it.sky.weather in SkyRule.FALLS }
        val run = i until (end ?: known(i))
        val here = fall(i)
        // Something stronger, or of another kind, is on its way.
        run.firstOrNull { j -> j > i && j <= i + AHEAD && fall(j).let { it.strength > here.strength || it.frozen != here.frozen } }?.let { j ->
            return listOf("${here.name},", if (fall(j).run { frozen == here.frozen && strength == HEAVY }) "heavy from ${clock(j)}" else "${coming(j)} from ${clock(j)}")
        }
        val weaker = run.firstOrNull { fall(it).strength < here.strength }
        val stop = weaker ?: end
        val mine = i until (stop ?: known(i))
        val what = when {
            mine.any { gap(it) } -> "${if (here.strength == STORM) "Storms" else if (here.strength == ICE) "Ice" else here.name.removePrefix("Heavy ").replaceFirstChar(Char::uppercase)} on and off"
            // Neither drizzle nor heavy.
            here.strength == PLAIN && mine.all { windy(it) } -> "${here.name} and wind"
            here.strength == PLAIN && mine.all { (hours[it].told?.precipIn ?: 1.0) < if (here.frozen) LIGHT_SNOW else LIGHT } -> "Light ${here.name.lowercase()}"
            else -> here.name
        }
        return listOf(what, stop?.let { "until ${far(i, it)}" } ?: asLong(i))
    }

    private fun fall(i: Int): Fall {
        val h = hours[i]
        val t = h.told
        val inches = t?.precipIn ?: 0.0
        return when (h.sky.weather) {
            Weather.Thunder -> Fall("Thunderstorms", false, STORM)
            Weather.Ice -> Fall(if (t?.text == "sleet") "Sleet" else "Freezing rain", true, ICE)
            Weather.Snow -> if (inches >= .1 || (t?.snowIn ?: 0.0) >= 1) Fall("Heavy snow", true, HEAVY) else Fall("Snow", true, PLAIN)
            Weather.Rain -> if (inches >= .3) Fall("Heavy rain", false, HEAVY) else Fall("Rain", false, PLAIN)
            else -> Fall("Drizzle", false, DRIZZLE)
        }
    }

    /** A dry hour that the picture leaves in the rain. */
    private fun gap(i: Int) = hours[i].run { sky.weather in SkyRule.FALLS && told != null && !wetHour(told) }

    /** What begins at hour [j], as the end of a sentence. */
    private fun coming(j: Int): String {
        val first = fall(j)
        val end = endOf(j) { it.sky.weather in SkyRule.FALLS } ?: known(j)
        val soon = (j until minOf(end, j + 3)).map(::fall)
        return when {
            soon.any { it.strength == STORM } -> "storms"
            first.strength == ICE -> if (first.name == "Sleet") "sleet" else "ice"
            first.frozen -> "snow"
            // Rain that begins with some drizzle is rain.
            soon.any { it.strength == PLAIN || it.strength == HEAVY } -> "rain"
            else -> "drizzle"
        }
    }

    // Nothing falls.

    private fun dry(i: Int): List<String> {
        val h = hours[i]
        val weather = h.sky.weather
        val what = what(i)
        val turn = change(i)
        // Rain and fog before all else; wind only if neither comes, and heat only when it is near.
        fun first(near: Int, of: (Weather) -> Boolean) = (i + 1..minOf(i + near, known(i) - 1)).firstOrNull { hours[it].sky.weather.let { w -> w != weather && of(w) } }
        val next = first(AHEAD) { it in SkyRule.FALLS || it == Weather.Fog } ?: first(AHEAD) { it == Weather.Wind } ?: first(SOON) { it == Weather.Heat }
        if (i == 0 && shower != null) return listOf("$what,", "${if (shower.snow) "snow" else "a shower"} at ${clock(shower.from)}")
        if (weather in STRONG) return when {
            turn == null -> listOf(what, asLong(i))
            next == turn && hours[turn].sky.weather in SkyRule.FALLS -> listOf("$what,", begins(turn))
            weather == Weather.Heat && next != null && hours[next].sky.weather in SkyRule.FALLS -> listOf("$what,", begins(next))
            weather == Weather.Heat && hours[turn].night -> listOf(what, "until dark")
            else -> listOf(what, "until ${far(i, turn)}")
        }
        if (next != null) return listOf("$what,", begins(next))
        val sun = suns.firstOrNull { it.time > moment(i) }
        val before = sun?.let { s -> (i until hours.size).takeWhile { hours[it].time < s.time } }.orEmpty()
        val told = sun != null && before.isNotEmpty() && before.all { hours[it].told != null } && before.last() + 1 < hours.size
        if (turn != null && turn <= i + SOON) return listOf("$what,", clouds(turn, weather))
        if (told && sun != null) {
            // What changes with the dawn or the dusk does not cut the night or the day short.
            if (turn == null || hours[turn].time >= sun.time - (if (sun.rises) 2 else 1) * HOUR) {
                val close = sun.time - moment(i) <= if (sun.rises) 3 * HOUR else 2 * HOUR
                if (close) return listOf("$what,", "${if (!sun.rises) "sunset at" else if (weather == Weather.Clear || weather == Weather.Snowy) "sun from" else "sunrise at"} ${clock(sun.time)}")
                return lasting(i, before.filter { turn == null || it < turn }, sun, what)
            }
        }
        if (turn != null && turn <= i + AHEAD) return listOf(what, "until ${far(i, turn)}")
        // The forecast ends before the sun turns: how it is, and no word about how long.
        val air = air(i until known(i)) ?: return listOf(what, asLong(i))
        return when (weather) {
            Weather.Few -> listOf(air.replaceFirstChar(Char::uppercase), "with some cloud")
            Weather.Overcast -> listOf("Gray", "and $air")
            Weather.Snowy -> if (h.night) listOf("Clear", "and $air") else listOf(what)
            else -> listOf(what, "and $air")
        }
    }

    /** The same sky until the sun turns. */
    private fun lasting(i: Int, all: List<Int>, sun: SunTurn, what: String): List<String> {
        val weather = hours[i].sky.weather
        val until = if (!sun.rises) "until dark" else if (sun.time - moment(i) > 6 * HOUR) "all night" else "until sunrise"
        val air = air(all)
        return when {
            what != "Gray sky" && weather == Weather.Overcast -> listOf(what, until)
            weather == Weather.Overcast -> listOf("Gray but dry", until)
            air == null || what == NEW_SNOW -> listOf(what, until)
            weather == Weather.Clear || weather == Weather.Snowy -> listOf("$what and $air", until)
            else -> listOf("$what,", "$air ${if (sun.rises) "all night" else until}")
        }
    }

    /** How the air is in all of these hours, in one word; null where they differ or nobody told. */
    private fun air(all: Iterable<Int>): String? {
        val told = all.mapNotNull { hours[it].told }
        val wind = told.mapNotNull { it.windMph }
        if (told.size < all.count() || wind.size < told.size || told.any { it.tempF == null }) return null
        val feels = told.map { feelsLike(it.tempF, it.dewpointF, it.windMph) ?: it.tempF!! }
        val word = AIR.firstOrNull { (from, to, _) -> feels.all { it >= from && it <= to } }?.third
        return if (word in HARD) word else if (wind.min() >= 13) "breezy" else word
    }

    private fun what(i: Int): String {
        val h = hours[i]
        val t = h.told
        return when (h.sky.weather) {
            Weather.Clear -> if (h.night) "Clear" else "Sunny"
            Weather.Few -> "Some cloud"
            Weather.Overcast -> if (windy(i)) "Gray and windy" else "Gray sky"
            Weather.Snowy -> if (h.night) "Clear" else NEW_SNOW
            Weather.Wind -> if ((t?.windMph ?: 0.0) >= 30 || (t?.gustMph ?: 0.0) >= 45) "Strong wind" else "Windy"
            Weather.Heat -> if ((t?.dewpointF ?: 0.0) >= 68) "Hot and humid" else "Very hot"
            else -> h.sky.weather.name
        }
    }

    private fun begins(j: Int): String = when (hours[j].sky.weather) {
        Weather.Fog -> "fog from ${clock(j)}"
        Weather.Wind -> "windy from ${clock(j)}"
        Weather.Heat -> "very hot from ${clock(j)}"
        else -> {
            val what = coming(j)
            val short = hours.getOrNull(j + 1)?.run { told != null && sky.weather !in SkyRule.FALLS } == true
            when {
                !short || what == "drizzle" || fall(j).frozen -> "$what from ${clock(j)}"
                what == "storms" -> "a storm at ${clock(j)}"
                else -> "a shower at ${clock(j)}"
            }
        }
    }

    /** Another cover of clouds. */
    private fun clouds(j: Int, before: Weather): String {
        val night = hours[j].night
        return when (hours[j].sky.weather) {
            Weather.Clear, Weather.Snowy -> if (night || before == Weather.Few) "clear from ${clock(j)}" else "sun from ${clock(j)}"
            Weather.Few -> if (before != Weather.Overcast) "cloud from ${clock(j)}" else if (night) "clearer from ${clock(j)}" else "${if ((hours[j].told?.cloud ?: 99.0) <= 45) "sun" else "brighter"} from ${clock(j)}"
            else -> if (night && before != Weather.Few) "cloud from ${clock(j)}" else "gray from ${clock(j)}"
        }
    }

    // The small line.

    private fun line(i: Int, headline: String): String? {
        val h = hours[i]
        val falls = h.sky.weather in SkyRule.FALLS
        return (if (falls) snow(i, headline) else null) ?: gusts(i) ?: (if (falls) rest(i, headline) else null) ?: feels(i) ?: (if (falls) null else later(i, headline)) ?: turn(i, if (i == 0) 3 else 2) ?: sun(i, headline) ?: turn(i, 1)
    }

    private fun gusts(i: Int): String? {
        fun gust(j: Int) = hours[j].told?.gustMph?.let { units.toWind(it).roundToInt() }
        if ((hours[i].told?.gustMph ?: 0.0) < 30) return null
        val stretch = (i until minOf(known(i), i + AHEAD)).takeWhile { (hours[it].told?.gustMph ?: 0.0) >= 30 }
        val top = stretch.maxByOrNull { gust(it) ?: 0 } ?: return null
        val now = gust(i) ?: return null
        val most = gust(top) ?: return null
        return if (most - now < 3) "Gusts to $now ${units.windLabel}." else "Gusts to $most ${units.windLabel} by ${clock(hours[top].time)}."
    }

    /** What still comes down of the snow that falls. */
    private fun snow(i: Int, headline: String): String? {
        if (hours[i].sky.weather != Weather.Snow) return null
        val end = endOf(i) { it.sky.weather == Weather.Snow } ?: return null
        val inches = (i until end).sumOf { hours[it].told?.takeIf { h -> h.snowy == true }?.snowIn ?: 0.0 }
        val metric = units.precipitationUnit == PrecipitationUnit.MM
        val deep = (if (metric) inches * 2.54 else inches).roundToInt()
        return if (deep < if (metric) 2 else 1) null else "${if (metric) "$deep cm" else "$deep″"} more by ${far(i, end).takeUnless { it in headline } ?: "then"}."
    }

    /** What goes on falling when that of the headline is over. */
    private fun rest(i: Int, headline: String): String? {
        val end = endOf(i) { it.sky.weather in SkyRule.FALLS } ?: return null
        val until = "until ${far(i, end)}"
        if (headline.endsWith(until)) return null
        val last = (i until end).map(::fall)
        val change = last.indexOfFirst { it.strength != last[0].strength || it.frozen != last[0].frozen }
        if (change < 0) return null
        val tail = last.drop(change)
        // Of a rest that is again of several kinds nobody makes a short line.
        return if (tail.any { it.frozen != tail[0].frozen }) null
        else if (tail.maxOf { it.strength } <= last[0].strength) "${tail.maxByOrNull { it.strength }!!.name} $until." else "Over by ${far(i, end)}."
    }

    private fun feels(i: Int): String? {
        val t = hours[i].told ?: return null
        val temperature = t.tempF ?: return null
        val feels = feelsLike(temperature, t.dewpointF, t.windMph) ?: return null
        return if (feels >= 90 && feels - temperature >= 3 && hours[i].sky.weather !in SkyRule.FALLS || temperature <= 40 && temperature - feels >= 8) "Feels like ${degrees(units.toTemp(feels).roundToInt())}." else null
    }

    /** The next rain, when it is too far for the headline: "Rain on Friday morning." */
    private fun later(i: Int, headline: String): String? {
        val j = (i + 1 until known(i)).firstOrNull { hours[it].sky.weather in SkyRule.FALLS } ?: return null
        if (j <= i + AHEAD && hours[i].sky.weather !in STRONG) return null
        val what = coming(j).replaceFirstChar(Char::uppercase)
        if (j <= i + AHEAD) return "$what from ${clock(j)}.".takeUnless { clock(j) in headline }
        val at = Instant.ofEpochMilli(hours[j].time).atZone(zone)
        return when (at.hour) {
            in 0..4 -> "$what early ${name(at.toLocalDate())}."
            else -> "$what ${name(at.toLocalDate())} ${part(at.hour)}."
        }
    }

    /** Where the temperature is on its way to. Less than [step] degrees to and fro is no way; from what was measured to what is expected there are often two. */
    private fun turn(i: Int, step: Int): String? {
        val here = temperature(i) ?: return null
        var end = i
        var up = false
        var high = i
        var low = i
        for (q in i + 1 until minOf(hours.size, i + 24)) {
            val v = temperature(q) ?: break
            if (v > temperature(high)!!) high = q
            if (v < temperature(low)!!) low = q
            if (end == i) {
                up = v >= here + step
                if (!up && v > here - step) continue
            } else if (if (up) v <= temperature(end)!! - step else v >= temperature(end)!! + step) break
            end = if (up) high else low
        }
        if (end == i) return null
        return "${if (up) "Up" else "Down"} to ${degrees(temperature(end)!!)} by ${clock(hours[end].time)}."
    }

    private fun sun(i: Int, headline: String): String? {
        val next = suns.firstOrNull { it.time > moment(i) }?.takeIf { it.time - moment(i) < 24 * HOUR } ?: return null
        val at = clock(next.time)
        return if (at in headline) null else "${if (next.rises) "Sunrise" else "Sunset"} at $at."
    }

    // Times.

    private fun moment(i: Int) = if (i == 0) maxOf(now, hours[0].time) else hours[i].time

    private fun date(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()

    /** When the weather of hour [i] begins. */
    private fun clock(i: Int) = clock(hours[i].turns ?: hours[i].time)

    /** "8 PM", "midnight", "3:20 PM", "20:00": as it stands in a sentence. */
    fun clock(time: Long): String {
        val at = Instant.ofEpochMilli(time).atZone(zone)
        return when {
            units.clockFormat == ClockFormat.H12 && at.minute == 0 && at.hour == 0 -> "midnight"
            units.clockFormat == ClockFormat.H12 && at.minute == 0 && at.hour == 12 -> "noon"
            else -> label(time)
        }
    }

    /** "12 AM", "8 PM", "3:20 PM", "20:00". */
    fun label(time: Long): String = if (Instant.ofEpochMilli(time).atZone(zone).minute == 0) units.hourText(time, zone.id) else units.timeOf(time, zone.id)

    /** As [clock]; so far ahead that one could take it for an hour of today, the day: "early Friday", "Friday", "late Friday". */
    private fun far(i: Int, j: Int): String {
        val time = hours[j].time
        if (j <= i + AHEAD || date(time) == date(hours[i].time)) return clock(j)
        val at = Instant.ofEpochMilli(time).atZone(zone)
        return when (at.hour) {
            0 -> "late ${name(at.toLocalDate().minusDays(1))}"
            // "until early Wednesday" is as wide as the narrowest phone.
            in 1..5 -> name(at.toLocalDate()).let { if (it.length > 8) it else "early $it" }
            in 6..17 -> name(at.toLocalDate())
            else -> "late ${name(at.toLocalDate())}"
        }
    }

    /** The first hour after [i] that is told and not as [same] wants it; null when none is told before it, or none comes. */
    private fun endOf(i: Int, same: (StoryHour) -> Boolean): Int? {
        for (j in i + 1 until hours.size) if (hours[j].told == null) return null else if (!same(hours[j])) return j
        return null
    }

    /** The first hour after [i] about which nothing is told. */
    private fun known(i: Int): Int = (i until hours.size).firstOrNull { hours[it].told == null } ?: hours.size

    /** The hour of the next weather that is worth a word: another cover of clouds only if it stays for two hours. */
    private fun change(i: Int): Int? {
        val end = known(i)
        return (i + 1 until end).firstOrNull { j -> kind(j) != kind(i) && (kind(j) !in QUIET || kind(i) !in QUIET || j + 1 >= end || kind(j + 1) == kind(j)) }
    }

    private fun kind(i: Int): Weather = hours[i].sky.weather

    /** For a weather whose end nobody has told. */
    private fun asLong(i: Int): String {
        val end = known(i)
        // Shortly before the dawn it is the day that counts.
        val sun = suns.firstOrNull { it.time > moment(i) + if (it.rises) 3 * HOUR else 0 }
        val wind = hours[i].told?.windMph
        val same = (i until end).all { (kind(it) == kind(i)) || kind(i) in SkyRule.FALLS && kind(it) in SkyRule.FALLS }
        return when {
            same && sun != null && end > i + 3 && hours[end - 1].time + HOUR >= sun.time -> if (sun.rises) "all night" else if (sun.time - moment(i) > 4 * HOUR) "all day" else "into the night"
            wind == null -> ""
            wind <= 6 -> "and little wind"
            else -> "and ${wind(wind)} wind"
        }
    }

    private fun windy(i: Int) = hours[i].told.let { SkyRule.windy(it?.windMph, it?.gustMph) }

    private fun temperature(i: Int) = hours[i].told?.tempF?.let { units.toTemp(it).roundToInt() }

    private fun wind(mph: Double) = "${units.toWind(mph).roundToInt()} ${units.windLabel}"

    companion object {
        val NOTHING = Said(emptyList(), null)
        private const val HOUR = 3_600_000L
        private const val NEW_SNOW = "Sun on new snow"
        /** Of rain and storms so many hours ahead the headline speaks, and of another sky so many. */
        private const val AHEAD = 14
        private const val SOON = 6
        private const val DRIZZLE = 0
        private const val PLAIN = 1
        private const val HEAVY = 2
        private const val ICE = 3
        private const val STORM = 4
        /** Inches of water in the hour: "Light rain", "Light snow". */
        private const val LIGHT = .05
        private const val LIGHT_SNOW = .03
        private val STRONG = setOf(Weather.Fog, Weather.Wind, Weather.Heat)
        private val QUIET = setOf(Weather.Clear, Weather.Few, Weather.Overcast, Weather.Snowy)
        /** What the air feels like. They overlap: a day that moves about a limit still has a word. */
        private val AIR = listOf(
            Triple(-99.0, 12.0, "very cold"), Triple(-99.0, 32.0, "freezing"), Triple(24.0, 48.0, "cold"), Triple(44.0, 62.0, "cool"), Triple(56.0, 76.0, "mild"),
            Triple(70.0, 87.0, "warm"), Triple(83.0, 140.0, "hot"),
        )
        private val HARD = setOf("very cold", "freezing", "hot")

        fun degrees(shown: Int) = "$shown°"
        fun name(day: LocalDate): String = day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
        fun part(hour: Int) = when (hour) {
            in 0..4 -> "night"
            in 5..11 -> "morning"
            in 12..17 -> "afternoon"
            in 18..21 -> "evening"
            else -> "night"
        }
    }
}
