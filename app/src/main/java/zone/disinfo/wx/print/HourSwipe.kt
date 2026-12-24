package zone.disinfo.wx.print

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.gestures.DragScope
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlinx.coroutines.launch
import zone.disinfo.wx.ui.land.stepsTo

/** The laws of the web page's swipe, in dp and milliseconds. */
internal object SwipeLaw {
    /** An hour under the finger on a page of this width. */
    fun hour(width: Float): Float = 36 * min(1.1f, width / 412)

    /** Slower than this, dp a millisecond, a hand has laid the page down and not thrown it. */
    const val SLOW = .08f
    private const val DRAG = 325f
    /** A throw is over after so long. */
    const val THROW = 1625f

    /** The way of a throw of [speed] dp a millisecond after [millis]. */
    fun thrown(speed: Float, millis: Float): Float = speed * DRAG * (1 - exp(-min(millis, THROW) / DRAG))

    /** How long the page takes to lie down over the last [distance] dp. */
    fun rest(distance: Float): Float = min(620f, 300 + distance * if (distance < 26) 16 else 3)

    /** The share of that way after a share of that time. */
    fun ease(share: Float): Float = (1 - share.coerceIn(0f, 1f)).let { 1 - it * it * it }
}

/** The hour of the page under a finger: it follows the hand, runs on after a throw, and comes to rest at a whole hour. */
@Stable
internal class HourSwipe(val last: Int, first: Float = 0f) : DraggableState {
    var hour by mutableFloatStateOf(first.coerceIn(0f, last.toFloat()))
        private set
    /** Under a hand or on its way. */
    var moving by mutableStateOf(false)
        private set
    /** For people who asked for less motion: only whole hours, and nothing runs on. */
    var still by mutableStateOf(false)
    /** Dp an hour, and pixels a dp. */
    var way = 36f
    var density = 1f
    private var free = hour
    private val touch = MutatorMutex()

    val stop: Int get() = nearest(hour)

    private fun nearest(hour: Float) = floor(hour + .5f).toInt().coerceIn(0, last)

    private fun turnTo(hour: Float) {
        free = hour.coerceIn(0f, last.toFloat())
        this.hour = if (still) nearest(free).toFloat() else free
    }

    private val hand = object : DragScope {
        // Pulled to the right, earlier hours come in.
        override fun dragBy(pixels: Float) = turnTo(free - pixels / density / way)
    }

    override fun dispatchRawDelta(delta: Float) = hand.dragBy(delta)

    override suspend fun drag(dragPriority: MutatePriority, block: suspend DragScope.() -> Unit) = touch.mutate(dragPriority) { inMotion { hand.block() } }

    /** The hand lets go at [pixels] a second. */
    suspend fun release(pixels: Float) = touch.mutate {
        inMotion {
            val speed = -pixels / density / 1000
            if (!still && abs(speed) >= SwipeLaw.SLOW) {
                val from = free
                run(SwipeLaw.THROW) { millis ->
                    turnTo(from + SwipeLaw.thrown(speed, millis) / way)
                    free > 0 && free < last
                }
            }
            lieDown(nearest(free))
        }
    }

    /** To this whole hour, as somebody asks for it who does not swipe. */
    suspend fun go(stop: Int) = touch.mutate { inMotion { lieDown(stop.coerceIn(0, last)) } }

    private suspend fun lieDown(stop: Int) {
        val from = free
        val distance = abs(stop - from) * way
        if (!still && distance > .1f) SwipeLaw.rest(distance).let { long ->
            run(long) { millis ->
                turnTo(from + (stop - from) * SwipeLaw.ease(millis / long))
                true
            }
        }
        turnTo(stop.toFloat())
    }

    /** With every picture of the screen, until [millis] are over or [goOn] says no. */
    private suspend fun run(millis: Float, goOn: (Float) -> Boolean) {
        val start = withFrameNanos { it }
        while (true) {
            val t = withFrameNanos { (it - start) / 1e6f }
            if (!goOn(min(t, millis)) || t >= millis) return
        }
    }

    private inline fun inMotion(work: () -> Unit) {
        moving = true
        try {
            work()
        } finally {
            moving = false
        }
    }
}

/**
 * Moves [swipe] sideways under a finger and hands it to screen readers as one thing with a value: [name] says what it is, [value] which hour is
 * seen. Swiping up and down there changes the hour, and so do the two actions in the menu.
 */
internal fun Modifier.hourSwipe(swipe: HourSwipe, name: String, value: () -> String): Modifier = composed {
    val scope = rememberCoroutineScope()
    fun step(by: Int): Boolean {
        val to = swipe.stop + by
        if (by == 0 || to !in 0..swipe.last) return false
        scope.launch { swipe.go(to) }
        return true
    }
    semantics(mergeDescendants = true) {
        contentDescription = name
        stateDescription = value()
        progressBarRangeInfo = ProgressBarRangeInfo(swipe.stop.toFloat(), 0f..swipe.last.toFloat(), (swipe.last - 1).coerceAtLeast(0))
        setProgress { step(stepsTo(it, swipe.stop)) }
        customActions = buildList {
            if (swipe.stop < swipe.last) add(CustomAccessibilityAction("Next hour") { step(1) })
            if (swipe.stop > 0) add(CustomAccessibilityAction("Previous hour") { step(-1) })
        }
    }
        // A finger on a page that still runs holds it.
        .draggable(swipe, Orientation.Horizontal, startDragImmediately = swipe.moving, onDragStopped = { swipe.release(it) })
}
