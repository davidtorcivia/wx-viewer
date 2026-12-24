package zone.disinfo.wx.ui.land

import android.animation.ValueAnimator
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.gestures.DragScope
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Land units that pass while the hand crosses the screen: six hours of the even stretch. */
private const val SWEEP = 168.0
/** On a wide screen the hand need not go farther than this many dp for them. */
private val SWEEP_DP = 520.dp
/** What a thrown land keeps of its speed, by a factor e every 1 / [FRICTION] seconds. */
private const val FRICTION = 4.2
/** How fast it comes to rest. More than [FRICTION], so that it never swings past the stop. */
private const val SETTLE = 8.0
/** Land units a second; faster than this nothing could be seen. */
private const val FASTEST = 860.0
/** Stops farther apart than this are days. */
private const val DAYLIKE = 6 * 3_600_000L

/** Comes to rest at [to] from [from] with the speed it has, without swinging: a critically damped spring. */
internal class LandGlide(from: Double, private val to: Double, speed: Double) {
    private val gap = from - to
    private val drive = speed + SETTLE * gap

    fun at(seconds: Double): Double = to + (gap + drive * seconds) * exp(-SETTLE * seconds)

    /** So near, and so slow, that nobody sees it arrive. */
    fun rests(seconds: Double): Boolean = seconds > .05 && abs(at(seconds) - to) < .05 && abs(at(seconds + .1) - to) < .05
}

/**
 * The land under the finger. It moves [WeatherTimeState] and is moved by it: under a hand and after a throw the state
 * holds the stop nearest to what is seen, and once nobody touches the land it lies exactly at its stop. The hour that
 * runs now follows the clock.
 */
@Stable
internal class LandDrag(private val state: WeatherTimeState, land: LandForecast, now: Long) : DraggableState {
    private var land by mutableStateOf(land)
    private var now by mutableStateOf(now)
    /** No glide and no hours in between, for people who asked the phone for less motion. */
    var still by mutableStateOf(false)
    /** How much land passes under a hand that moves one pixel. */
    internal var unitsPerPixel = 1.0
    private val touch = MutatorMutex()
    var moving by mutableStateOf(false)
        private set
    /** What this drag last wrote into [state]; anything else there comes from somebody else. */
    private var written = state.picked

    private val axis get() = land.axis
    private var place by mutableDoubleStateOf(rest())
    private val hand = object : DragScope {
        // Pulled to the right, earlier hours come in.
        override fun dragBy(pixels: Float) = move(place - pixels * unitsPerPixel, pick = true)
    }

    /** The moment that is seen, also in between two stops. */
    val time: Long
        get() {
            val axis = axis ?: return now
            return if (still) chosen(axis) else axis.time(place).coerceIn(axis.stops.first(), axis.stops.last())
        }

    /** The number of the stop that is chosen, and the last one. */
    val stop: Int get() = axis?.let { it.stops.binarySearch(chosen(it)) } ?: 0
    val last: Int get() = axis?.stops?.lastIndex ?: 0

    /** The time of a stop; now where there is no land at all. */
    fun timeOf(stop: Int): Long = axis?.stops?.get(stop) ?: now

    /** The hour that runs now, which began at or before now. */
    private fun current(axis: LandAxis): Long = axis.stops.lastOrNull { it <= now } ?: axis.stops.first()

    private fun chosen(axis: LandAxis): Long = state.moment(land, now)?.let(axis::settle) ?: current(axis)

    private fun rest(): Double = axis?.let { it.x(chosen(it)) } ?: 0.0

    /** A new forecast or a later hour keeps the moment, not the place; also under a hand and on the way to a stop. */
    fun update(land: LandForecast, now: Long) {
        if (land === this.land && now == this.now) return
        val before = axis
        this.land = land
        this.now = now
        val axis = axis ?: return
        if (!moving || before == null) place = rest()
        else if (axis !== before) move(axis.x(before.time(place)), pick = false)
    }

    private fun move(x: Double, pick: Boolean) {
        val axis = axis ?: return
        place = x.coerceIn(axis.x(axis.stops.first()), axis.x(axis.stops.last()))
        if (pick) pick(axis, axis.settle(axis.time(place)))
    }

    private fun pick(axis: LandAxis, stop: Long) {
        written = stop.takeIf { it != current(axis) }
        if (state.picked != written) state.pick(written)
    }

    override suspend fun drag(dragPriority: MutatePriority, block: suspend DragScope.() -> Unit) = touch.mutate(dragPriority) { inMotion { hand.block() } }

    override fun dispatchRawDelta(delta: Float) = hand.dragBy(delta)

    private inline fun inMotion(block: () -> Unit) {
        moving = true
        try {
            block()
        } finally {
            moving = false
        }
    }

    /** The hand lets go at [speed] pixels a second; the land lies down at the stop that it reaches. */
    suspend fun release(speed: Float) = touch.mutate {
        val axis = axis ?: return@mutate
        val v = (-speed * unitsPerPixel).coerceIn(-FASTEST, FASTEST)
        val to = axis.settle(axis.time(if (still) place else place + v / FRICTION))
        glide(to, v, pick = true)
        this.axis?.let { pick(it, it.settle(to)) }
        // An hour that is over and that nobody measured cannot be chosen.
        arrive()
    }

    /** To the stop with this number, as a screen reader asks for it. It is chosen at once, so that two calls are two stops. */
    suspend fun go(stop: Int) {
        val axis = axis ?: return
        pick(axis, axis.stops[stop.coerceIn(0, axis.stops.lastIndex)])
        lieDown()
    }

    /** To what [state] holds, if somebody else has changed it. */
    suspend fun follow() {
        if (state.picked == written) return
        written = state.picked
        lieDown()
    }

    private suspend fun lieDown() = touch.mutate { arrive() }

    /** Glides to the chosen stop, and on if another one is chosen when it gets there: a new hour may have begun. */
    private suspend fun arrive() {
        while (true) {
            val axis = axis ?: return
            val to = chosen(axis)
            if (place == axis.x(to)) return
            glide(to, 0.0, pick = false)
        }
    }

    /** Aims at a time: a new forecast on the way may bring an axis on which it lies elsewhere. */
    private suspend fun glide(to: Long, speed: Double, pick: Boolean) {
        val from = axis ?: return
        if (!still) inMotion {
            val glide = LandGlide(place, from.x(to), speed)
            val start = withFrameNanos { it }
            var t = 0.0
            while (!glide.rests(t)) {
                t = (withFrameNanos { it } - start) / 1e9
                val x = glide.at(t)
                val axis = axis ?: return
                move(if (axis === from) x else axis.x(from.time(x)), pick)
            }
        }
        axis?.let { place = it.x(to) }
    }
}

/** Whether the phone may move pictures; asked again whenever the page comes back. */
@Composable
internal fun rememberMotion(): Boolean {
    var motion by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { motion = ValueAnimator.areAnimatorsEnabled() }
    return motion
}

@Composable
internal fun rememberLandDrag(state: WeatherTimeState, land: LandForecast, now: Long, motion: Boolean = rememberMotion()): LandDrag {
    val drag = remember(state) { LandDrag(state, land, now) }
    drag.still = !motion
    LaunchedEffect(drag, land, now) { drag.update(land, now) }
    LaunchedEffect(drag) { snapshotFlow { state.picked }.collect { drag.follow() } }
    return drag
}

/**
 * Moves [drag] sideways under a finger and hands it to screen readers as one thing with a value: [name] says what it is,
 * [value] which moment is chosen. Swiping up and down changes the hour, and so do the two actions in the menu.
 */
internal fun Modifier.landDrag(drag: LandDrag, name: String, value: () -> String): Modifier = composed {
    val scope = rememberCoroutineScope()
    val widest = with(LocalDensity.current) { SWEEP_DP.toPx() }
    fun step(by: Int): Boolean {
        val to = drag.stop + by
        if (by == 0 || to !in 0..drag.last) return false
        scope.launch { drag.go(to) }
        return true
    }
    onSizeChanged { drag.unitsPerPixel = SWEEP / minOf(it.width.toFloat(), widest).coerceAtLeast(1f) }
        .semantics(mergeDescendants = true) {
            contentDescription = name
            stateDescription = value()
            if (drag.last > 0) {
                progressBarRangeInfo = ProgressBarRangeInfo(drag.stop.toFloat(), 0f..drag.last.toFloat(), (drag.last - 1).coerceAtLeast(0))
                setProgress { to -> step(stepsTo(to, drag.stop)) }
                // Far days have one stop each.
                fun what(from: Int) = if (drag.timeOf(from + 1) - drag.timeOf(from) > DAYLIKE) "day" else "hour"
                customActions = buildList {
                    if (drag.stop < drag.last) add(CustomAccessibilityAction("Next ${what(drag.stop)}") { step(1) })
                    if (drag.stop > 0) add(CustomAccessibilityAction("Previous ${what(drag.stop - 1)}") { step(-1) })
                }
            }
        }
        // A finger on land that still glides holds it.
        .draggable(drag, Orientation.Horizontal, startDragImmediately = drag.moving, onDragStopped = { drag.release(it) })
}

/** At least one stop in the wanted direction: a screen reader asks for a twentieth of the way, which may be less than one. */
internal fun stepsTo(wanted: Float, stop: Int): Int {
    val by = wanted - stop
    return if (abs(by) < .01f) 0 else if (abs(by) < 1) (if (by > 0) 1 else -1) else by.roundToInt()
}
