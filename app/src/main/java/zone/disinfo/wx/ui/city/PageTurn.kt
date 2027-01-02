package zone.disinfo.wx.ui.city

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import zone.disinfo.wx.city.press.StripAxis
import zone.disinfo.wx.print.SwipeLaw

/**
 * Which hour or day the page shows, under the finger and by itself. All stops lie on one long sheet: the hours [SwipeLaw.hour] dp apart, then a whole
 * page to the first day, and from day to day a page less ten. Ways are in dp of that sheet, speeds in dp a millisecond; both count to later hours.
 *
 * [place], [hour] and [wall] change with every picture of a movement: read them where it is drawn or laid out, never while composing. [stop] changes only when another one is nearest.
 */
@Stable
internal class PageTurn(private val stops: List<PageStop>, first: Int = 0) {
    private val last = stops.indexOfLast { it is PageHour }.coerceAtLeast(0)
    private val end = stops.lastIndex.coerceAtLeast(0)
    private var broad = 412f
    private var free = first.coerceIn(0, end).toFloat()
    private var running: Job? = null

    /** In stops: 1.5 is half way from the second to the third. */
    var place by mutableFloatStateOf(free)
        private set

    /** The number of the stop that is nearest. */
    val stop: Int by derivedStateOf { nearest(place) }

    /** For people who asked for less motion: only whole stops, and nothing runs on. */
    var still = false

    /** Whether it moves by itself. */
    val runs: Boolean get() = running?.isActive == true

    /** Nobody holds it, and it does not move. */
    var rests by mutableStateOf(true)
        private set

    /** On the axis of the story; between two stops it runs evenly. */
    val hour: Float
        get() {
            val i = place.toInt().coerceIn(0, end)
            val from = stops[i].at.toFloat()
            return from + (stops.getOrNull(i + 1)?.let { it.at - from } ?: 0f) * (place - i)
        }

    /** How far the wall of the days has come in, in dp of a page [width] wide: 0 at the last hour, [width] at the first day, and from there on day by day. */
    fun wall(width: Float): Float = behind(place, width)

    private fun behind(place: Float, width: Float) = (place - last).let { if (it <= 0) 0f else if (it <= 1) it * width else width + (it - 1) * (width - DAY_LESS) }

    /** Whether the first day, or one behind it, is on the page alone, and whether it is so at least in part. */
    val onWall: Boolean by derivedStateOf { end > last && place >= last + 1 }
    val nearWall: Boolean by derivedStateOf { place > last }

    /** The number of the day that is nearest, once the first is wholly there. */
    val day: Int get() = stop - last - 1

    /** The last hour, or on the way from it to the first day. */
    val isEve: Boolean by derivedStateOf { place >= last && place < last + 1 }

    /** The hour that belongs under the page: while the wall comes in still the last one, and on it that at which the nearest day is printed. */
    fun glass(isPrinted: (PageDay) -> Int?): Float = if (place <= last) hour else if (place < last + 1) stops[last].at.toFloat() else stops[stop].let { (it as? PageDay)?.let(isPrinted) ?: it.at }.toFloat()

    /** The picture is so many dp wide. */
    fun lies(width: Float) {
        broad = width
    }

    private fun nearest(place: Float) = floor(place + .5f).toInt().coerceIn(0, end)

    private fun way(place: Float): Float = min(place, last.toFloat()) * SwipeLaw.hour(broad) + behind(place, broad)

    private fun at(way: Float): Float {
        val hours = last * SwipeLaw.hour(broad)
        val over = way - hours
        return (if (over <= 0) way / SwipeLaw.hour(broad) else if (over <= broad) last + over / broad else last + 1 + (over - broad) / (broad - DAY_LESS)).coerceIn(0f, end.toFloat())
    }

    private fun put(place: Float) {
        free = place.coerceIn(0f, end.toFloat())
        this.place = if (still) nearest(free).toFloat() else free
    }

    /* ---------------------------------------------------------------- a hand on the picture */

    /** A finger on a page that still runs holds it. */
    fun hold() {
        running?.cancel()
        running = null
        rests = false
    }

    fun drag(by: Float) = put(at(way(free) + by))

    /** At once at a [place] between two stops, as a finger could hold it. */
    fun show(place: Float) {
        hold()
        put(place)
        rests = true
    }

    /**
     * The hand lets go with [speed]. [from]: the [place] at which it began. Days are pages: there a quick stroke, or one over a third of the page, turns
     * one of them, a very hard one two; the hours run on after a throw and come to rest at a whole one.
     */
    fun release(scope: CoroutineScope, speed: Float, from: Float) {
        val begun = nearest(from)
        val moved = way(free) - way(from)
        val quick = abs(speed) > .2f && abs(moved) > 20 || abs(speed) > .12f && abs(moved) > broad * .12f && speed * moved > 0
        val to = if (quick) sign(speed) else if (abs(moved) > broad * .3f) sign(moved) else 0f
        if (begun < last || end == last || begun == last && (if (to != 0f) to else sign(moved)) < 0) return run(scope) { fling(speed) }
        val stop = (begun + to.toInt() * if (abs(speed) > HARD) 2 else 1).coerceIn(last, end)
        run(scope) { glide(stop, (200 + distance(stop) * .55f).coerceIn(200f, 430f), SwipeLaw::ease) }
    }

    private suspend fun fling(speed: Float) {
        if (!still && abs(speed) >= SwipeLaw.SLOW) {
            val from = way(free)
            frames { millis ->
                put(at(from + SwipeLaw.thrown(speed, millis)))
                millis < SwipeLaw.THROW && free > 0 && free < end
            }
        }
        lieDown()
    }

    private suspend fun lieDown() = nearest(free).let { glide(it, SwipeLaw.rest(distance(it)), SwipeLaw::ease) }

    /** To the nearest stop, if a finger has held the page between two. */
    fun settle(scope: CoroutineScope) = run(scope) { lieDown() }

    /* ---------------------------------------------------------------- to a place that somebody names */

    fun travel(scope: CoroutineScope, stop: Int) = run(scope) { glide(stop.coerceIn(0, end), (360 + 17 * sqrt(distance(stop))).coerceIn(420f, 1350f), ::soft) }

    /** One stop on or back, by a key or a screen reader. False: there is none. */
    fun step(scope: CoroutineScope, by: Int): Boolean {
        val to = stop + by
        if (by == 0 || to !in 0..end) return false
        run(scope) { glide(to, 260f, SwipeLaw::ease) }
        return true
    }

    /** The stop that lies nearest to an [hour] of the axis. */
    fun stopAt(hour: Float): Int = nearest(placeOf(hour))

    private fun placeOf(hour: Float): Float {
        val i = stops.indexOfLast { it.at <= hour }.coerceAtLeast(0)
        val from = stops[i].at
        val to = stops.getOrNull(i + 1)?.at ?: return i.toFloat()
        return (i + (hour - from) / (to - from)).coerceAtLeast(0f)
    }

    /** Shows how it is done, once: a little way out and back. */
    fun nod(scope: CoroutineScope) = run(scope) {
        if (still || end == 0) return@run
        for ((to, long) in listOf(NOD to 900f, 0f to 1200f)) way(free).let { from ->
            frames { millis ->
                val share = min(1f, millis / long)
                put(at(from + (to - from) * share * share * (3 - 2 * share)))
                share < 1
            }
        }
    }

    /* ---------------------------------------------------------------- a hand on the strip of hours, which has a scale of its own */

    /** Pulls the strip to [x], measured as [StripAxis] does. */
    fun strip(x: Float) {
        hold()
        put(placeOf(StripAxis.hour(x).coerceAtLeast(0f)))
    }

    fun releaseStrip(scope: CoroutineScope, speed: Float) {
        if (abs(speed) <= .25f || still) return settle(scope)
        val to = stopAt(StripAxis.hour(StripAxis.x(hour) + speed * 260).coerceAtLeast(0f))
        run(scope) { glide(to, (380 + abs(speed) * 260).coerceIn(400f, 900f), SwipeLaw::ease) }
    }

    /* ---------------------------------------------------------------- movement */

    private fun distance(stop: Int) = abs(way(stop.toFloat()) - way(free))

    private fun run(scope: CoroutineScope, move: suspend () -> Unit) {
        hold()
        running = scope.launch {
            move()
            rests = true
        }
    }

    private suspend fun glide(stop: Int, long: Float, ease: (Float) -> Float) {
        val from = way(free)
        val to = way(stop.toFloat())
        if (!still && abs(to - from) > .1f) frames { millis ->
            put(at(from + (to - from) * ease(min(1f, millis / long))))
            millis < long
        }
        put(stop.toFloat())
    }

    /** With every picture of the screen, as long as [goOn] says so. */
    private suspend fun frames(goOn: (Float) -> Boolean) {
        val start = withFrameNanos { it }
        while (goOn(withFrameNanos { (it - start) / 1e6f })) Unit
    }

    companion object {
        /** So much less than a page lies between two days. */
        const val DAY_LESS = 10f
        private const val HARD = 3.6f
        private const val NOD = 22f

        /** Begins and ends softly. */
        private fun soft(share: Float) = if (share < .5f) 8 * share.pow(4) else 1 - (2 - 2 * share).pow(4) / 2
    }
}

/**
 * What of [turn] is read just now. The page prints fifty hours a second, words cannot follow: the number changes at most every 90 ms, the words every 200,
 * and while the hours fly they are not there at all, since nobody could read them and they would be behind the picture.
 */
@Stable
internal class PageReading(private val turn: PageTurn) {
    var number by mutableIntStateOf(turn.stop)
        private set
    var words by mutableIntStateOf(turn.stop)
        private set
    var flies by mutableStateOf(false)
        private set

    /** Follows the page as long as somebody waits for it: immediate at rest, lightly paced while flying. */
    suspend fun follow() = coroutineScope {
        launch {
            snapshotFlow { turn.stop to turn.rests }.collect { (stop, rests) ->
                number = stop
                if (!rests) delay(32)
            }
        }
        launch {
            snapshotFlow { turn.stop to turn.rests }.collect { (stop, rests) ->
                words = stop
                if (!rests) delay(75)
            }
        }
        launch {
            var speed = 0f
            var before = turn.place
            var then = System.nanoTime()
            snapshotFlow { turn.place }.collectLatest { place ->
                val now = System.nanoTime()
                val millis = (now - then) / 1e6f
                speed = if (millis > 0 && millis < 200) speed * .6f + abs(place - before) / millis * 1000 * .4f else 0f
                before = place
                then = now
                flies = !turn.still && !turn.nearWall && speed > if (flies) 3.5f else 7f
                delay(90)
                speed = 0f
                flies = false
            }
        }
    }
}
