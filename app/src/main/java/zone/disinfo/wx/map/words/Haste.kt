package zone.disinfo.wx.map.words

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max

/**
 * How well lines and times can still be read while a finger throws the map. They are drawn by the screen and the paint by its
 * own thread, one picture apart at worst (see [zone.disinfo.wx.map.paint.PaintFlight]); at rest and in a slow drag nobody sees
 * that, in a fast one the times would swim upon their paper. So they go while the map flies and are back a moment after it has slowed down.
 */
internal class Haste {
    /** 1 to be read, 0 gone. */
    var calm = 1f
        private set
    private var last: Camera? = null

    fun of(camera: Camera, seconds: Double): Float {
        val old = last
        last = camera
        if (old == null || seconds <= 0) return calm
        val dt = seconds.coerceAtMost(.1).toFloat()
        // The way of the middle, or of the rim when it is zoomed or turned, dp a second.
        val way = hypot((camera.x - old.x) * camera.scale, (camera.y - old.y) * camera.scale).toFloat()
        val rim = max(camera.width, camera.height) / 2
        val speed = (way + rim * (abs(ln(camera.scale / old.scale)).toFloat() + abs(Math.toRadians(camera.bearing - old.bearing)).toFloat())) / max(dt, 1 / 240f)
        val to = 1 - ease((speed - SLOW) / (FAST - SLOW))
        // Away in a twentieth of a second, back in a quarter.
        calm = if (to < calm) max(to, calm - dt / .05f) else minOf(to, calm + dt / .25f)
        return ease(calm)
    }

    private companion object {
        const val SLOW = 200f
        const val FAST = 700f
    }
}
