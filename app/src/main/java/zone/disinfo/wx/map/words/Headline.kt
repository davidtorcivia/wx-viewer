package zone.disinfo.wx.map.words

import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import zone.disinfo.wx.data.PrecipKind
import zone.disinfo.wx.data.RainNowcast

/**
 * The words at the head of the map. [first] and [second] stand on two lines, broken after the
 * comma; [dateline] is the small line above them; [spoken] is the sentence for TalkBack, without the
 * dateline, so that it changes only when the weather does.
 */
data class Headline(
    val dateline: String,
    val first: String,
    val second: String?,
    val spoken: String,
    /** The next change at the place, for the lines on the map to agree with. */
    val change: Change? = null,
) {
    val text: String
        get() = if (second == null) first else "$first, $second"

    data class Change(val at: Long, val from: Int, val to: Int, val kind: PrecipKind)
}

/** Everything the headline depends on besides the rain itself. */
data class Occasion(
    val place: String,
    val clock: PlaceClock,
    /** The real time. */
    val now: Long,
    /** The minute the map shows. */
    val shown: Long,
    /** The map follows the clock; nobody has moved the time scale. */
    val live: Boolean = true,
    /** The server's minutes for this place, those the alerts speak from. Null for other places. */
    val nowcast: RainNowcast? = null,
)

/**
 * One short sentence: what falls, and the next true change within the hour.
 *
 * Only the last minute told is kept, so that a new scan moving a change by a minute or two does
 * not rewrite the sentence.
 */
class HeadlineTeller {
    private var told: Headline.Change? = null
    private var place = ""

    /** [coming]: the first pictures are still on their way, which is not the same as none. */
    fun tell(story: RainStory?, o: Occasion, coming: Boolean = false): Headline {
        if (o.place != place) told = null
        place = o.place
        val dateline = dateline(story, o)
        if (story == null || story.spells.isEmpty() || story.spells.all { it.step < 0 }) {
            told = null
            val none =
                if (story != null) "No radar here"
                else if (coming) "The radar is on its way" else "No radar picture"
            return Headline(dateline, none, null, "$none.")
        }
        val age = o.now - story.lastScan
        if (o.live && age > RainNowcast.MAX_SCAN_AGE_MILLIS) return old(story, o, dateline, age)
        val i = story.at(o.shown)
        val here = story.spells.getOrNull(i)
        if (here == null || here.step < 0) {
            told = null
            val none = if (here == null) "No radar picture" else "No radar here"
            return Headline(dateline, none, null, "$none.")
        }
        val now = name(here.step, here.kind)
        val (change, words) = next(story, i, o) ?: return still(story, i, o, dateline, now)
        val forecast = change.at > story.lastScan
        val spoken =
            "$now${if (words.joined) "" else ","} ${words.spoken}." +
                if (forecast) " Forecast from the movement of the rain." else ""
        val oneLine = words.joined
        return Headline(
            dateline,
            if (oneLine) "$now ${words.short}" else now,
            if (oneLine) words.tail else words.short,
            spoken,
            change,
        )
    }

    /** [joined] words follow the first ones without a comma; [tail] then has the second line. */
    private data class Words(
        val short: String,
        val spoken: String,
        val joined: Boolean = false,
        val tail: String? = null,
    )

    private fun next(story: RainStory, i: Int, o: Occasion): Pair<Headline.Change, Words>? {
        val here = story.spells[i]
        var small: Pair<Headline.Change, Words>? = null
        for (j in i + 1 until story.spells.size) {
            val s = story.spells[j]
            if (s.step < 0 || s.from - o.shown > HOUR) break
            val lead = (s.from - story.lastScan) / PlaceClock.MINUTE
            // Rain at all can be promised for the hour, its heavy heart only for a part of it.
            val trusted =
                if (here.step == 0) RainSteps.LIGHT else maxOf(s.step, here.step)
            if (lead > RainSteps.reachMinutes(trusted)) break
            val change = settled(Headline.Change(s.from, here.step, s.step, s.kind), story, o)
            val then = harder(story, j)
            val words = words(here, change, then, story, o)
            // Light to steady and back is worth a word only when nothing greater follows.
            val great =
                s.step == 0 ||
                    here.step == 0 ||
                    s.step >= RainSteps.HEAVY ||
                    here.step >= RainSteps.HEAVY ||
                    s.kind != here.kind
            if (great) return (change to words).also { told = change }
            if (small == null && s.step != here.step) small = change to words
        }
        told = small?.first
        return small
    }

    /** Heavier than it began, within ten minutes of its beginning. */
    private fun harder(story: RainStory, j: Int): RainStory.Spell? {
        val s = story.spells[j]
        return story.spells
            .drop(j)
            .takeWhile { it.step > 0 && it.from - s.from <= 10 * PlaceClock.MINUTE }
            .filter {
                it.step >= RainSteps.HEAVY &&
                    (it.from - story.lastScan) / PlaceClock.MINUTE <=
                        RainSteps.reachMinutes(it.step)
            }
            .maxByOrNull { it.step }
    }

    /** The minute already told stays while the new reading is within two of it. */
    private fun settled(c: Headline.Change, story: RainStory, o: Occasion): Headline.Change {
        // Half an hour ahead a single minute would claim more than anyone can know.
        val far = c.at - story.lastScan >= 30 * PlaceClock.MINUTE
        val minute =
            if (far) maxOf(o.clock.floor(c.at + 150_000, 5), o.clock.ceil(o.shown + 1, 5))
            else o.clock.floor(c.at, 1)
        val before = told
        val at =
            if (
                before != null &&
                    before.to == c.to &&
                    (before.from == 0) == (c.from == 0) &&
                    abs(before.at - minute) <= 2 * PlaceClock.MINUTE &&
                    before.at > o.shown
            )
                before.at
            else minute
        return c.copy(at = server(c.copy(at = at), story, o) ?: at)
    }

    /**
     * The alert for this place names a minute too. Where the two agree within [CLOSE] the headline
     * says the alert's minute, so that phone and map never differ by a hair.
     */
    private fun server(c: Headline.Change, story: RainStory, o: Occasion): Long? {
        val minutes = served(o) ?: return null
        if (c.at < story.lastScan) return null
        val rates = minutes.rateMmH
        fun step(i: Int): Int {
            val rate = rates.getOrNull(i) ?: return -1
            val kind = minutes.kinds.getOrNull(i) ?: PrecipKind.RAIN
            return (RainSteps.VERY_HEAVY downTo 1).firstOrNull {
                rate >= RainSteps.rate(it, kind)
            } ?: 0
        }
        return rates.indices
            .filter { it > 0 }
            .filter {
                val a = step(it - 1)
                val b = step(it)
                a >= 0 && b >= 0 &&
                    if (c.to > c.from) a < c.to && b >= c.to else a > c.to && b <= c.to
            }
            .map { minutes.timeMillis + it * minutes.stepSeconds * 1_000L }
            .map { o.clock.floor(it, 1) }
            .filter { abs(it - c.at) <= CLOSE && it > o.shown }
            .minByOrNull { abs(it - c.at) }
    }

    private fun served(o: Occasion): RainNowcast? =
        o.nowcast?.takeIf { o.live && it.isFresh(o.now) && it.hasTypedRates }

    /** Does the server also see the rain begin or end, only at quite another minute or never? */
    private fun doubtful(c: Headline.Change, story: RainStory, o: Occasion): Boolean {
        val minutes = served(o) ?: return false
        if (c.at <= story.lastScan || (c.from == 0) == (c.to == 0)) return false
        val event = minutes.activeRain(o.now)
        val at =
            if (c.from == 0) event?.startMillis ?: return event == null
            else event?.endMillis ?: return event != null
        return abs(at - c.at) > CLOSE
    }

    private fun words(
        here: RainStory.Spell,
        c: Headline.Change,
        then: RainStory.Spell?,
        story: RainStory,
        o: Occasion,
    ): Words {
        val doubt = doubtful(c, story, o)
        val at = if (doubt) maxOf(o.clock.floor(c.at + 150_000, 5), o.clock.ceil(o.shown + 1, 5)) else c.at
        val time = (if (doubt) "about " else "") + o.clock.short(at)
        val full = (if (doubt) "about " else "") + o.clock.full(at)
        fun w(before: String, joined: Boolean = false) =
            Words("$before $time", "$before $full", joined)
        val what = name(then?.step ?: c.to, c.kind).lowercase(Locale.US)
        return when {
            here.step == 0 && doubt -> w("${c.kind.label} possible from")
            here.step == 0 &&
                (then != null || c.to >= RainSteps.HEAVY || c.kind != PrecipKind.RAIN) ->
                Words("until $time", "until $full, then $what", true, "then $what")
            here.step == 0 -> w("until", true)
            c.to == 0 -> w("until", true)
            c.kind != here.kind -> w("turning to ${c.kind.label} by")
            c.to < c.from -> w("easing by")
            c.to == RainSteps.VERY_HEAVY -> w("very heavy from")
            c.to == RainSteps.HEAVY -> w("heavy from")
            else -> w("harder from")
        }
    }

    private fun still(
        story: RainStory,
        i: Int,
        o: Occasion,
        dateline: String,
        now: String,
    ): Headline {
        told = null
        val here = story.spells[i]
        val server = served(o)
        val event = server?.activeRain(o.now)
        val start = event?.startMillis
        // The alert speaks of rain the map does not carry here: say so, with its uncertainty.
        if (here.step == 0 && start != null && start > o.shown && start - o.shown <= HOUR) {
            val at = maxOf(o.clock.floor(start + 150_000, 5), o.clock.ceil(o.shown + 1, 5))
            val kind = (event.kind ?: PrecipKind.RAIN).takeIf { it != PrecipKind.UNKNOWN }
            val what = "${(kind ?: PrecipKind.RAIN).label} possible from about"
            return Headline(
                dateline,
                now,
                "$what ${o.clock.short(at)}",
                "$now, $what ${o.clock.full(at)}.",
            )
        }
        val sure =
            here.until - o.shown >= HOUR - 5 * PlaceClock.MINUTE &&
                (here.step < RainSteps.HEAVY || here.until <= story.lastScan)
        return if (sure) {
            val words = "$now for the next hour"
            if (now.length > 12) Headline(dateline, now, "for the next hour", "$words.")
            else Headline(dateline, words, null, "$words.")
        } else Headline(dateline, now, null, "$now.")
    }

    private fun old(story: RainStory, o: Occasion, dateline: String, age: Long): Headline {
        told = null
        val i = story.at(story.lastScan - PlaceClock.MINUTE)
        val then = story.spells.getOrNull(i)?.takeIf { it.step >= 0 }
        val span = span(age)
        if (then == null) return Headline(dateline, "Radar $span old", null, "The radar is $span old.")
        val was = "${name(then.step, then.kind)} at ${o.clock.short(story.lastScan)}"
        return Headline(
            dateline,
            was,
            "radar $span old",
            "The radar is $span old. At ${o.clock.full(story.lastScan)}: " +
                "${name(then.step, then.kind).lowercase(Locale.US)}.",
        )
    }

    private fun span(ms: Long): String {
        // In fives, or the sentence would change every minute.
        val minutes = ms / PlaceClock.MINUTE / 5 * 5
        return when {
            minutes < 90 -> "$minutes minutes"
            minutes < 48 * 60 -> "${(minutes + 30) / 60} hours"
            else -> "${(minutes + 720) / 1440} days"
        }
    }

    private fun dateline(story: RainStory?, o: Occasion): String {
        val t = o.clock.at(o.shown)
        val today = o.clock.at(o.now)
        val clock = o.clock.full(o.shown)
        if (o.live) return "${o.place}, ${o.clock.full(o.now)}"
        return when {
            t.toLocalDate() != today.toLocalDate() && abs(o.now - o.shown) > 12 * HOUR ->
                "${o.place}, ${t.format(if (t.year == today.year) DAY else DAY_YEAR)}, $clock"
            story != null && o.shown > story.lastScan -> "${o.place}, forecast for $clock"
            else -> "${o.place}, radar at $clock"
        }
    }

    companion object {
        const val HOUR = 3_600_000L
        const val CLOSE = 5 * PlaceClock.MINUTE
        private val DAY = DateTimeFormatter.ofPattern("MMMM d", Locale.US)
        private val DAY_YEAR = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US)

        /** Dry, Light rain, Rain, Heavy rain, Very heavy rain, and the same of snow and ice. */
        fun name(step: Int, kind: PrecipKind): String {
            val what = if (kind == PrecipKind.UNKNOWN) "precipitation" else kind.label
            return when (step) {
                0 -> "Dry"
                1 -> "Light $what"
                2 -> what.replaceFirstChar { it.uppercase() }
                3 -> "Heavy $what"
                else -> "Very heavy $what"
            }
        }
    }
}
