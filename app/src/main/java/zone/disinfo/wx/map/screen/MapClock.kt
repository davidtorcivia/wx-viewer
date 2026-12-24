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
) {
    val from = now - BACK
    /** The far end of the scale. */
    val end = now + AHEAD
    /** A scan ten minutes old says nothing of the hour to come. */
    val fresh = scan != null && now - scan >= -120 && now - scan < FRESH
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
    /** The minute at which the short stretch begins. */
    private var start = held
    /** Everything is played and no short stretch, and the zoom of the picture before. */
    private var whole = true
    private var seen = FAR
    /** Something has been shown while it followed the clock, from which it may not jump. */
    private var followed = false

    /** [drift]: how many dp the rain goes over the glass in one second of weather, see [PaintPlan.pace]. */
    fun play(span: MapSpan, zoom: Double = FAR, drift: Double = 0.0) {
        // Around now, unless a finger has chosen another place to begin.
        val long = long(zoom, drift)
        start = if (!live && shown < span.until - 1) shown else maxOf(span.live - long / 3, span.from)
        whole = whole(span, long)
        runs = if (whole && live) span.from else start
        seen = zoom
        rest = 0.0
        mode = Mode.PLAYING
    }

    /** Seconds of weather in one run: as much as takes [LONGEST] seconds, but not less than the rain needs to change at all. */
    private fun long(zoom: Double, drift: Double) = maxOf(LONGEST * PaintPlan.pace(zoom, drift), LEAST)

    /** From afar everything is played, from the first scan on. */
    private fun whole(span: MapSpan, long: Double) = long >= span.until - span.from

    /**
     * What is played. Close by, where the rain goes slowly, a short stretch that begins again and again where it [start]ed: a third of it
     * before now and the rest after, or from the chosen minute on.
     */
    private fun stretch(span: MapSpan, zoom: Double, drift: Double): ClosedFloatingPointRange<Double> {
        val long = long(zoom, drift)
        val all = whole(span, long)
        // Whoever goes nearer while it plays sees on from there, and then again what lies around that minute.
        val moved = whole != all || abs(zoom - seen) > .02
        if (moved) {
            if (!all) start = maxOf(if (whole) span.from else start, runs - long / 3)
            whole = all
            seen = zoom
        }
        if (all) return span.from..span.until
        val from = start.coerceIn(span.from, maxOf(span.from, span.until - long / 3))
        return from..minOf(from + long, span.until)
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
                val all = stretch(span, zoom, drift)
                val begin = maxOf(span.first, all.start).coerceAtMost(span.until)
                val finish = maxOf(all.endInclusive, begin)
                if (rest > 0) {
                    rest -= seconds
                    if (rest <= 0) runs = begin
                } else {
                    // The scans of the beginning are still on their way: wait for them, as long as any will come.
                    if (runs < span.first) {
                        if (span.whole) runs = begin
                    } else runs += seconds.coerceIn(0.0, .1) * PaintPlan.pace(zoom, drift) / (1 shl speed)
                    if (runs >= finish) {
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
        /** Seconds that one run of the weather takes at full speed, at most. */
        const val LONGEST = 24.0
        /** Seconds of weather that one run shows at least. */
        const val LEAST = 120.0
        const val REST = 1.5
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
