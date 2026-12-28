package zone.disinfo.wx.map.screen

import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import zone.disinfo.wx.map.words.Camera
import zone.disinfo.wx.map.words.PlaceClock
import zone.disinfo.wx.map.words.RainOverTime
import zone.disinfo.wx.map.words.SpotWords

/** What the page says of itself. All of it is about the map; nothing here speaks of the weather at a place. */
internal object MapSayings {
    /** The time over the knob: the minute the map shows. An old scan says there how old it is. */
    fun time(shown: Double, span: MapSpan, at: PlaceClock): String {
        val clock = at.full((shown * 1000).toLong())
        val old = span.scan != null && !span.fresh && span.now > span.scan && abs(shown - span.scan) < 60
        return if (old) "$clock, ${age(span.now - span.scan!!)} old" else clock
    }

    /** The same for the ear, with what is seen and what is told. [minute] in whole minutes. */
    fun spoken(live: Boolean, minute: Long, span: MapSpan, at: PlaceClock, layer: String = "radar"): String {
        val clock = at.full(minute * 1000)
        return when {
            span.scan == null -> if (live) "Now, no $layer" else "$clock, no $layer"
            live && span.fresh -> "Now, $clock"
            live -> "${layer.replaceFirstChar(Char::uppercase)} at ${at.full(span.scan.toLong() * 1000)}, ${age(span.now - span.scan, true)} old"
            minute > span.scan -> "$clock, forecast"
            else -> "$clock, $layer"
        }
    }

    /** A time of the day, with the day only when it is another one than that of [now]. Epoch milliseconds. */
    fun clock(ms: Long, now: Long, at: PlaceClock): String {
        val then = at.at(ms)
        val clock = at.full(ms)
        return if (then.toLocalDate() == at.at(now).toLocalDate()) clock else "${then.format(DAY)} $clock"
    }

    /** What a touched spot says of the warning that lies there. [expires] in epoch seconds, 0 where it is not told. */
    fun warning(title: String, expires: Long, now: Long, at: PlaceClock): String =
        if (expires <= 0) title else "$title until ${clock(expires * 1000, now, at)}"

    /** The reading of a spot for the ear, said once and not again while the rain goes on. */
    fun reading(says: SpotWords): String = "At this spot: ${aloud(says.spoken)}."

    /** Signs that a voice would spell are said in full. */
    fun aloud(text: String) = text.replace(SmokeWords.UNIT, "micrograms per cubic meter").replace(ONE, "$1 mile").replace(MILES, "$1 miles").replace("250+", "more than 250")

    private val ONE = Regex("\\b(1) mi\\b")
    private val MILES = Regex("\\b(\\d+) mi\\b")
    private val DAY = DateTimeFormatter.ofPattern("EEE", Locale.US)

    fun age(seconds: Double, long: Boolean = false): String {
        val minutes = (seconds / 60).toInt()
        fun of(n: Int, short: String, word: String) = "$n ${if (!long) short else if (n == 1) word else word + "s"}"
        return when {
            minutes < 90 -> of(minutes, "min", "minute")
            minutes < 48 * 60 -> of((minutes + 30) / 60, "h", "hour")
            else -> of((minutes + 720) / 1440, "days", "day")
        }
    }

    enum class Sight { WHOLE, BLIND, COMING }

    /** Whether most of the glass lies beyond every radar, or on ground that is still being fetched. Neither is dry. */
    fun sight(rain: RainOverTime, camera: Camera, at: Long): Sight {
        var blind = 0
        var coming = 0
        for (j in 0 until SIDE) for (i in 0 until SIDE) {
            val sx = camera.width * (i + .5f) / SIDE
            val sy = camera.height * (j + .5f) / SIDE
            val x = camera.worldX(sx, sy)
            val y = camera.worldY(sx, sy)
            if (!rain.strength(x, y, at).isNaN()) continue
            if (rain.asked(x, y, at)) blind++ else coming++
        }
        val half = SIDE * SIDE / 2
        return if (blind > half) Sight.BLIND else if (blind + coming > half) Sight.COMING else Sight.WHOLE
    }

    private const val SIDE = 9

    /** All that may be wrong with the map. */
    data class Trouble(
        val offline: Boolean = false,
        /** The clock of the saved pictures, null when there are none. */
        val saved: String? = null,
        val server: MapRain.Trouble = MapRain.Trouble.NONE,
        /** The server has not answered of late, though the map has pictures. */
        val missed: Boolean = false,
        /** The clock of the newest scan. */
        val newest: String = "",
        /** Another minute than that scan's is shown, so that its age does not stand over the knob. */
        val aside: Boolean = false,
        /** The land could not be had. */
        val bare: Boolean = false,
        /** There is no scan at all, and whether some may still come. */
        val empty: Boolean = false,
        val waiting: Boolean = false,
        val sight: Sight = Sight.WHOLE,
        val span: MapSpan,
        /** The warnings on the map are old: of this time, empty when they never came. */
        val warnings: String? = null,
        val frost: Boolean = false,
        /** What the map shows, in a sentence. */
        val layer: String = "radar",
    )

    /** One short line. [spoken]: the same without what changes with every minute, so that it is not said again and again. */
    data class Notice(val text: String, val spoken: String = text)

    /** The gravest of it, null when all is well. The age of the radar stands over the knob, and here when the knob is elsewhere. */
    fun notice(t: Trouble): Notice? {
        val old = t.aside && t.span.scan != null && !t.span.fresh
        if (old && !t.offline)
            return Notice("Newest ${t.layer} ${t.newest}, ${age(t.span.now - t.span.scan!!)} old", "The newest ${t.layer} is of ${t.newest}")
        return when {
            t.offline && t.empty && !t.waiting -> "Offline, no ${t.layer} saved here"
            t.offline && t.saved != null -> "Offline, saved ${t.saved}"
            t.offline && old -> "Offline, newest ${t.layer} ${t.newest}"
            t.offline -> "Offline"
            t.server == MapRain.Trouble.OUT_OF_REACH || t.missed -> "The ${t.layer} cannot be reached"
            t.server == MapRain.Trouble.OTHER_SOURCE -> "Only the plain radar can be had, under \u00a9"
            t.empty -> if (t.waiting) "The ${t.layer} is on its way" else if (t.layer == "radar") "No radar picture" else "No ${t.layer} to be had"
            t.bare -> "The land could not be loaded"
            t.sight == Sight.BLIND -> "No radar here"
            t.sight == Sight.COMING -> "The radar is on its way"
            t.layer == "radar" && t.span.fresh && !t.span.moves -> "No movement known yet, so no forecast"
            t.warnings != null -> if (t.warnings.isEmpty()) "Warnings cannot be had now" else "Warnings as of ${t.warnings}"
            t.frost -> "Some of this may be sleet or freezing rain"
            else -> null
        }?.let { Notice(it) }
    }
}
