package zone.disinfo.wx.map.screen

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.floor

/** What the time scale spans; seconds since 1970. */
internal data class MapSpan(
    val now: Double,
    /** The newest scan, null without radar. */
    val scan: Double?,
    /** The oldest scan that is here. Before it nothing can be shown yet. */
    val loaded: Double? = null,
    /** Every scan asked for is here or will not come. */
    val whole: Boolean = true,
) {
    val from = now - BACK
    /** The far end of the scale. */
    val end = now + AHEAD
    /** A scan older than ten minutes says nothing of the hour to come. */
    val fresh = scan != null && now - scan in -120.0..FRESH
    /** The last minute that can be shown: an hour after the newest scan, or that scan. */
    val until = when {
        scan == null -> now
        fresh -> minOf(scan + AHEAD, end)
        else -> scan
    }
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

    fun play(span: MapSpan) {
        // From the beginning, unless a finger has chosen another place to begin.
        runs = if (live || shown >= span.until - 1) span.from else shown
        rest = 0.0
        mode = Mode.PLAYING
    }

    fun pause() {
        if (playing) mode = Mode.HELD
    }

    fun follow() {
        mode = Mode.LIVE
    }

    /** A finger moves the scale. Close to now it takes hold of the clock again. */
    fun seek(time: Double, span: MapSpan, snap: Double = 0.0) {
        if (kotlin.math.abs(time - span.live) <= snap) {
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

    /**
     * [seconds] have passed on the wall since the last picture. [still]: no motion, playing goes
     * from scan to scan.
     */
    fun tick(seconds: Double, span: MapSpan, still: Boolean = false) {
        when (mode) {
            Mode.LIVE -> shown = span.live
            Mode.HELD ->
                // Left lying for hours the held minute has gone from the scale.
                if (shown < span.from) {
                    follow()
                    shown = span.live
                } else shown = shown.coerceAtMost(span.until)
            Mode.PLAYING -> {
                if (rest > 0) {
                    rest -= seconds
                    if (rest <= 0) runs = span.first
                } else {
                    // The scans of the beginning are still on their way: wait for them, as long as any will come.
                    val begin = span.first
                    if (runs < begin) {
                        if (span.whole) runs = begin
                    } else runs += seconds.coerceIn(0.0, .1) * RATE / (1 shl speed)
                    if (runs >= span.until) {
                        runs = span.until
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
        /** Seconds of weather in one second: three hours in a quarter of a minute, as the old radar ran. */
        const val RATE = 800.0
        const val REST = 1.5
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
