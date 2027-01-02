package zone.disinfo.wx.ui.city

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The sheet of Details on its way up and down: it follows the finger, and by itself it opens or closes. */
@Stable
internal class PagePull(open: Boolean = false) {
    /** 0 shut, 1 open. For drawing and layout only. */
    var at by mutableFloatStateOf(if (open) 1f else 0f)
        private set
    /** Where it is, or where it goes. */
    var open by mutableStateOf(open)
        private set
    private var held by mutableStateOf(false)
    /** Whether there is anything to be seen of it. */
    val seen: Boolean by derivedStateOf { held || this.open || at > 0 }
    /** Of the sheet as it is laid out, in dp. */
    var high by mutableFloatStateOf(0f)
    var still = false
    private var grip = 0f
    private var running: Job? = null

    fun hold() {
        running?.cancel()
        grip = at
        held = true
    }

    /** The finger is [up] dp over the place where it began. */
    fun drag(up: Float) {
        if (high > 0) at = (grip + up / high).coerceIn(0f, 1f)
    }

    /** It lets go with [speed] upwards, dp a millisecond. A slow stroke counts by its way: a finger's breadth is meant. */
    fun release(scope: CoroutineScope, speed: Float) =
        go(scope, if (abs(speed) > .3f) speed > 0 else if (open) (1 - at) * high < FINGER else at * high > FINGER, speed)

    fun go(scope: CoroutineScope, to: Boolean, speed: Float = 0f) {
        open = to
        held = false
        running?.cancel()
        running = scope.launch {
            val end = if (to) 1f else 0f
            if (still) {
                at = end
            } else {
                val velocity = if (high > 0f) (speed * 1000f / high).coerceIn(-6f, 6f) else 0f
                animate(
                    initialValue = at,
                    targetValue = end,
                    initialVelocity = velocity,
                    animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
                ) { v, _ -> at = v.coerceIn(0f, 1f) }
            }
        }
    }

    private companion object {
        const val FINGER = 36f
    }
}

/** What the page does with a finger that neither turns the hours nor pulls the sheet. */
internal class PageTouches(
    /** Whether somebody may rest a finger here, and what follows after half a second. */
    val mayRest: (Offset) -> Boolean, val onRest: () -> Unit,
    val onTap: () -> Unit,
    /** Pulled down by so much that it cannot be chance. */
    val onPullDown: () -> Unit,
)

/**
 * One finger on the page. Within the first 7 dp it decides: sideways turns [turn], up and down moves [pull], and what goes by then is not the page's any more.
 * What a child has taken for itself, a link or the strip, is left to it, so this belongs on whatever holds them all.
 */
internal fun Modifier.pageStrokes(turn: PageTurn, pull: PagePull, scope: CoroutineScope, touches: () -> PageTouches): Modifier = pointerInput(turn, pull) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val free = !down.isConsumed
        val from = turn.place
        turn.hold()
        val pace = Pace()
        pace.add(down)
        var turns = false
        var pulls = false
        var began = down.position
        var isRested = false
        while (true) {
            val event = if (free && !turns && !pulls && !isRested && touches().mayRest(down.position)) {
                val gone = (currentEvent.changes.firstOrNull()?.uptimeMillis ?: down.uptimeMillis) - down.uptimeMillis
                withTimeoutOrNull((REST - gone).coerceAtLeast(1)) { awaitPointerEvent() }
            } else awaitPointerEvent()
            if (event == null) {
                isRested = true
                touches().onRest()
                continue
            }
            val finger = event.changes.firstOrNull { it.id == down.id }
            if (finger == null || finger.changedToUp() || !finger.pressed) {
                when {
                    turns -> turn.release(scope, -pace.of(finger).x / density, from)
                    pulls -> {
                        val gone = (finger?.position ?: began).y - began.y
                        if (!pull.open && pull.at == 0f && gone > DOWN * density) touches().onPullDown()
                        pull.release(scope, -pace.of(finger).y / density)
                    }
                    else -> {
                        // The strip may have sent it on its way with this very touch.
                        if (!turn.runs) turn.settle(scope)
                        if (finger != null && !finger.isConsumed && !isRested) touches().onTap()
                    }
                }
                finger?.takeIf { turns || pulls }?.consume()
                break
            }
            if (!turns && !pulls) {
                // The strip, a row that is pulled, a sheet that is longer than the page.
                if (finger.isConsumed && finger.positionChangeIgnoreConsumed() != Offset.Zero) {
                    turn.settle(scope)
                    break
                }
                val way = finger.position - down.position
                if (way.getDistance() < SLOP * density || isRested) continue
                if (abs(way.y) > abs(way.x) * 1.1f) pulls = true else turns = true
                if (pulls) {
                    // The finger may have stopped the hours on their way. They go to the nearest one, for this stroke is not theirs.
                    if (!turn.runs) turn.settle(scope)
                    pull.hold()
                }
                began = finger.position
                finger.consume()
                pace.add(finger)
                continue
            }
            pace.add(finger)
            if (turns) turn.drag(-finger.positionChange().x / density) else pull.drag(-(finger.position.y - began.y) / density)
            finger.consume()
        }
    }
}

/** For a row of words that can be pulled: it takes a finger that goes along it before the page does, which would turn the hours. Android itself waits longer than the page. */
@Composable
internal fun Pulled(content: @Composable () -> Unit) {
    val given = LocalViewConfiguration.current
    val density = LocalDensity.current.density
    val quick = remember(given, density) {
        object : ViewConfiguration by given {
            override val touchSlop = min(given.touchSlop, (SLOP - 1) * density)
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides quick, content = content)
}

/** How fast a finger goes: over its last few points. One that has stood still at the end does not throw. */
internal class Pace {
    private val times = LongArray(POINTS)
    private val points = Array(POINTS) { Offset.Zero }
    private var count = 0

    fun add(finger: PointerInputChange) {
        times[count % POINTS] = finger.uptimeMillis
        points[count % POINTS] = finger.position
        count++
    }

    /** Pixels a millisecond, when it leaves the glass with [up]. */
    fun of(up: PointerInputChange?): Offset {
        val newest = (count - 1) % POINTS
        val oldest = if (count > POINTS) count % POINTS else 0
        if (up == null || up.uptimeMillis - times[newest] > STANDS) return Offset.Zero
        return (points[newest] - points[oldest]) / (times[newest] - times[oldest]).coerceAtLeast(8).toFloat()
    }

    private companion object {
        const val POINTS = 6
        const val STANDS = 90
    }
}

/** Dp in which a finger decides, dp of a pull down, milliseconds of a resting finger. */
private const val SLOP = 7
private const val DOWN = 72
private const val REST = 500L
