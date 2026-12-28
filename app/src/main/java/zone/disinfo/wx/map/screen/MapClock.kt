package zone.disinfo.wx.map.screen

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sign
import zone.disinfo.wx.map.paint.PaintPlan

/** What the time scale spans; seconds since 1970. */
internal data class MapSpan(
    val now: Double,
    /** The newest scan, null without radar. */
    val scan: Double?,
    /** The oldest scan that is here. Before it nothing can be shown yet. */
    val loaded: Double? = null,
    /** Every scan asked for is here or will not come. */
    val whole: Boolean = true,
    /** The way of the rain in the newest scan is known. Without it there is no hour to come. */
    val moves: Boolean = true,
    /** Seconds for which the newest one is news. */
    val lasts: Double = FRESH,
) {
    val from = now - BACK
    /** The far end of the scale. */
    val end = now + AHEAD
    /** A scan ten minutes old says nothing of the hour to come. */
    val fresh = scan != null && now - scan >= -120 && now - scan < lasts
    /** The last minute that can be shown: an hour after the newest scan, or that scan. */
    val until = when {
        scan == null -> now
        fresh && moves -> minOf(scan + AHEAD, end)
        else -> scan
    }
    /** Whether the hour to come can be shown. */
    val tells = scan != null && until > scan
    /** Where the map stands when it follows the clock. */
    val live = minOf(now, until)
    /** The first minute that can be shown. */
    val first = maxOf(from, loaded ?: from).coerceAtMost(live)

    companion object {
        const val BACK = 7200.0
        const val AHEAD = 3600.0
        const val FRESH = 600.0
    }
}

/** The minute the map shows: it follows the clock, it plays, or it is held where a finger left it. */
@Stable
internal class MapClock(mode: Mode = Mode.LIVE, held: Double = 0.0, speed: Int = 0) {
    enum class Mode { LIVE, PLAYING, HELD }

    var mode by mutableStateOf(mode)
        private set

    /** Read this only while drawing: it changes with every picture. */
    var shown by mutableDoubleStateOf(held)
        private set

    /** 0 whole, 1 half, 2 quarter speed. */
    var speed by mutableIntStateOf(speed.coerceIn(0, 2))
        private set

    val live get() = mode == Mode.LIVE
    val playing get() = mode == Mode.PLAYING

    /** Seconds the last picture still stands before it begins anew. */
    private var rest = 0.0
    /** The even time behind [shown], which steps when motion is unwelcome. */
    private var runs = held
    /** The minute at which a run begins. */
    private var start = held
    /** Everything is played and no short stretch. That, and how long a stretch is, is settled when it begins and when the zoom changes. */
    private var whole = true
    /** Seconds of weather in a short stretch, by the speed the storm had when that was settled. */
    private var long = 0.0
    /** The zoom for which it was settled. */
    private var seen = FAR
    /** Seconds before the eye, at full speed, that this run has taken. */
    private var taken = 0.0
    /** Seconds of weather in a second; null when a run begins, for then there is nothing to ease from. */
    private var pace: Double? = null
    /** The zoom of the picture before, and dp a second of weather that the rain went there. */
    private var near = FAR
    private var went = 0.0
    /** Something has been shown while it followed the clock, from which it may not jump. */
    private var followed = false

    /** [drift]: how many dp the rain goes over the glass in one second of weather, see [PaintPlan.pace]. */
    fun play(span: MapSpan, zoom: Double = FAR, drift: Double = 0.0) {
        long = long(zoom, drift)
        whole = whole(span)
        // Around now, unless a finger has chosen another place to begin.
        start = if (!live && shown < span.until - 1) shown else if (whole) span.from else maxOf(span.live - long / 3, span.from)
        runs = start
        seen = zoom
        taken = 0.0
        pace = null
        rest = 0.0
        mode = Mode.PLAYING
    }

    /** Seconds of weather in one run: as much as takes [LONGEST] seconds, but not less than the rain needs to change at all. */
    private fun long(zoom: Double, drift: Double) = maxOf(LONGEST * PaintPlan.pace(zoom, drift), LEAST)

    /** From afar everything is played, from the first scan on. */
    private fun whole(span: MapSpan) = long >= span.until - span.from

    /**
     * The first minute of a run. Close by, where the rain goes slowly, it is a short stretch that begins again and again where it [start]ed: a
     * third of it before now and the rest after, or from the chosen minute on.
     */
    private fun begin(span: MapSpan) =
        maxOf(span.first, if (whole) span.from else minOf(start, span.until - long / 3)).coerceAtMost(span.until)

    /** Whoever goes nearer while it plays sees on from there, and then again what lies around that minute. */
    private fun nearer(span: MapSpan, zoom: Double, drift: Double) {
        if (abs(zoom - seen) <= .02) return
        seen = zoom
        long = long(zoom, drift)
        val before = whole
        whole = whole(span)
        if (!whole) start = maxOf(if (before) span.from else start, runs - long / 3)
        taken = if (whole) 0.0 else LONGEST * ((runs - start) / long).coerceIn(0.0, 1.0)
    }

    /**
     * The pace of this picture. It follows the zoom at once, for the way over the glass is what counts; when the storm itself is another, as
     * after a scan with other speeds, it gets there within half a second.
     */
    private fun ease(seconds: Double, zoom: Double, drift: Double): Double {
        val aim = PaintPlan.pace(zoom, drift)
        val old = pace
        var now = aim
        if (old != null) {
            val same = old * PaintPlan.pace(zoom, went * 2.0.pow(zoom - near)) / PaintPlan.pace(near, went)
            now = aim * (same / aim).pow(2.0.pow(-seconds / EASE))
        }
        near = zoom
        went = drift
        pace = now
        return now
    }

    /** A run is over at the end of the scale, or when it has taken its time; that is counted, so no change of speed can end it early. */
    private fun over(span: MapSpan) = runs >= span.until || if (whole) taken >= 2 * LONGEST else taken >= LONGEST && runs >= begin(span) + LEAST

    /** From the beginning again. What was to be played whole and took far too long, because the storm is faster elsewhere, becomes a short stretch. */
    private fun again(span: MapSpan, zoom: Double, drift: Double) {
        if (whole && taken >= 2 * LONGEST) {
            long = minOf(long(zoom, drift), (span.until - span.from) / 2)
            whole = false
            start = maxOf(span.live - long / 3, span.from)
        }
        runs = begin(span)
        taken = 0.0
        pace = null
    }

    fun pause() {
        if (playing) mode = Mode.HELD
    }

    /** Follows the clock again, at once: a finger asked for it. */
    fun follow() {
        mode = Mode.LIVE
        followed = false
    }

    /** A finger moves the scale. Close to now it takes hold of the clock again. */
    fun seek(time: Double, span: MapSpan, snap: Double = 0.0) {
        if (abs(time - span.live) <= snap) {
            shown = span.live
            follow()
            return
        }
        mode = Mode.HELD
        shown = time.coerceIn(span.from, span.until)
    }

    fun faster(step: Int) {
        speed = step.coerceIn(0, 2)
    }

    /** The clock's minute is not yet reached: it still leads there. */
    var leading by mutableStateOf(false)
        private set

    /**
     * [seconds] have passed on the wall since the last picture. [still]: no motion, playing goes
     * from scan to scan, and the map that follows the clock stands at the newest one. [drift]: see [play].
     */
    fun tick(seconds: Double, span: MapSpan, still: Boolean = false, zoom: Double = FAR, drift: Double = 0.0) {
        if (mode != Mode.LIVE) {
            followed = false
            leading = false
        }
        when (mode) {
            Mode.LIVE -> {
                val to = if (still && span.scan != null) span.scan.coerceIn(span.first, span.live) else span.live
                // An old scan stops speaking for now: then the map goes back to it within a second or two, and does not jump.
                val far = to - shown
                if (still || !followed || !leading && abs(far) <= CREEP) {
                    shown = to
                    leading = false
                } else {
                    // Half of the way in a quarter of a second, but never slower than it takes to arrive.
                    val step = maxOf(abs(far) * (1 - 2.0.pow(-seconds.coerceIn(0.0, .1) / .22)), seconds.coerceIn(0.0, .1) * 30)
                    shown = if (step >= abs(far)) to else shown + step * sign(far)
                    leading = shown != to
                }
                followed = true
            }
            Mode.HELD ->
                // Left lying for hours the held minute has gone from the scale.
                if (shown < span.from) {
                    follow()
                    shown = span.live
                } else shown = shown.coerceAtMost(span.until)
            Mode.PLAYING -> {
                val even = seconds.coerceIn(0.0, .1)
                nearer(span, zoom, drift)
                if (rest > 0) {
                    rest -= seconds
                    if (rest <= 0) again(span, zoom, drift)
                } else {
                    val pace = ease(even, zoom, drift)
                    // The beginning of the scale goes on with the clock from picture to picture: that is nothing to wait for.
                    if (runs < span.first && span.first - runs < CREEP) runs = begin(span)
                    if (runs < span.first) {
                        // The scans of the beginning are still on their way: wait for them, as long as any will come.
                        if (span.whole) runs = begin(span)
                    } else {
                        val step = even / (1 shl speed)
                        runs += step * pace
                        taken += step
                    }
                    if (over(span)) {
                        // Whoever goes nearer while it plays has perhaps already passed the end: it stops where it is.
                        runs = minOf(runs, span.until)
                        rest = REST
                    }
                }
                val at = runs.coerceIn(span.first, span.until)
                shown = if (still) (floor(at / STEP) * STEP).coerceAtLeast(span.first) else at
            }
        }
    }

    fun saved(): List<Any> = listOf(mode.name, shown, speed)

    companion object {
        /** A zoom from which three hours are seen in one go. */
        const val FAR = 5.0
        /** Seconds that a short stretch takes at full speed. Only where [LEAST] needs more, very near or when the storm is slow to come, it takes longer. */
        const val LONGEST = 24.0
        /** Seconds of weather that one run shows at least. */
        const val LEAST = 120.0
        const val REST = 1.5
        /** Seconds in which half of a change of pace is done. */
        private const val EASE = .1
        /** Seconds of weather that are no jump: what passes between two pictures of a map at rest, and a new minute. */
        private const val CREEP = 75.0
        const val STEP = 360.0

        fun restored(from: List<Any>) =
            MapClock(Mode.valueOf(from[0] as String), from[1] as Double, from[2] as Int)

        /**
         * Milliseconds until the map that follows the clock is worth a new picture: when heavy
         * weather, at a hundred kilometres an hour, has moved by a third of a dp.
         */
        fun creep(zoom: Double, lat: Double): Long {
            val metres = 40_075_017 * kotlin.math.cos(Math.toRadians(lat)) / (512 * Math.pow(2.0, zoom))
            return (metres / 3 / 27.8 * 1000).toLong().coerceIn(250, 5_000)
        }
    }
}
