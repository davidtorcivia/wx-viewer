package zone.disinfo.wx.ui.city

import androidx.compose.runtime.Stable
import zone.disinfo.wx.print.HourSwipe
import zone.disinfo.wx.print.SwipeLaw

/** Which hour or day the page shows, under the finger and by itself. [swipe] counts stops; [hour] is the same on the axis of the story. */
@Stable
internal class PageTurn(private val stops: List<PageStop>, first: Int = 0) {
    val swipe = HourSwipe(stops.lastIndex.coerceAtLeast(0), first.toFloat())

    /** The number of the stop that is nearest. */
    val stop: Int get() = swipe.stop

    /** Between two stops the axis runs evenly. */
    val hour: Float
        get() {
            val i = swipe.hour.toInt().coerceIn(stops.indices)
            val from = stops[i].at.toFloat()
            return from + (stops.getOrNull(i + 1)?.let { it.at - from } ?: 0f) * (swipe.hour - i)
        }

    /** How far the page has gone from the last hour to the first day, 0 to 1: there the picture becomes a print on a wall. */
    val wall: Float
        get() {
            val last = stops.indexOfLast { it is PageHour }
            return (swipe.hour - last).coerceIn(0f, 1f)
        }

    fun lies(width: Float, density: Float) {
        swipe.way = SwipeLaw.hour(width)
        swipe.density = density
    }

    /** To the stop that is nearest to an [hour] of the axis: a tap on the strip. */
    suspend fun to(hour: Float) = swipe.go(stops.indices.minBy { kotlin.math.abs(stops[it].at - hour) })
}
