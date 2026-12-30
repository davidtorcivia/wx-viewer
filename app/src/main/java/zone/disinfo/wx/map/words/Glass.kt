package zone.disinfo.wx.map.words

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/** Web mercator, 0..1. */
object World {
    fun x(lon: Double) = (lon + 180) / 360

    fun y(lat: Double) = .5 - ln(tan(PI / 4 + Math.toRadians(lat) / 2)) / (2 * PI)

    fun lon(x: Double) = x * 360 - 180

    fun lat(y: Double) = Math.toDegrees(2 * atan(exp((.5 - y) * 2 * PI)) - PI / 2)

    /** Kilometres to one whole width of the world, measured at y. */
    fun km(y: Double) = 40_075.0 * cos(Math.toRadians(lat(y)))

    /** dp to one whole width of the world (tiles of 512). */
    fun dp(zoom: Double) = 512 * 2.0.pow(zoom)
}

/** What the glass shows, in dp. The map never tilts. Bearing in degrees, clockwise. */
data class Camera(
    val x: Double,
    val y: Double,
    val zoom: Double,
    val width: Float,
    val height: Float,
    val bearing: Double = 0.0,
) {
    val scale: Double = World.dp(zoom)
    private val c = cos(Math.toRadians(bearing))
    private val s = sin(Math.toRadians(bearing))

    fun screenX(wx: Double, wy: Double): Float =
        (width / 2 + ((wx - x) * c + (wy - y) * s) * scale).toFloat()

    fun screenY(wx: Double, wy: Double): Float =
        (height / 2 + ((wy - y) * c - (wx - x) * s) * scale).toFloat()

    fun worldX(sx: Float, sy: Float): Double =
        x + ((sx - width / 2) * c - (sy - height / 2) * s) / scale

    fun worldY(sx: Float, sy: Float): Double =
        y + ((sx - width / 2) * s + (sy - height / 2) * c) / scale
}

/** A box on the glass, dp. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    /** How far apart two boxes are along the better axis; below zero they lie on each other. */
    fun gap(o: Box): Float =
        max(max(o.left - right, left - o.right), max(o.top - bottom, top - o.bottom))

    fun holds(px: Float, py: Float, air: Float = 0f): Boolean =
        px > left - air && px < right + air && py > top - air && py < bottom + air

    val area get() = (right - left) * (bottom - top)

    fun shifted(dx: Float, dy: Float) = Box(left + dx, top + dy, right + dx, bottom + dy)

    /** How far inside [o] this box stays; below zero it sticks out. */
    fun inside(o: Box): Float =
        minOf(left - o.left, top - o.top, minOf(o.right - right, o.bottom - bottom))

    companion object {
        fun around(x: Float, y: Float, halfWidth: Float, up: Float, down: Float) =
            Box(x - halfWidth, y - up, x + halfWidth, y + down)
    }
}

/**
 * A name of the map, or anything else that belongs to a spot of land and must stay legible: it
 * travels with the ground but keeps its size. Offsets in dp from the spot.
 */
data class LandBox(
    val x: Double,
    val y: Double,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** The wide faint name of a state: a number of the weather may stand on it, and then it goes. */
    val yields: Boolean = false,
) {
    fun on(camera: Camera): Box {
        val sx = camera.screenX(x, y)
        val sy = camera.screenY(x, y)
        return Box(sx + left, sy + top, sx + right, sy + bottom)
    }
}

/** What lies on the glass beside the rain's own words. */
data class Surroundings(
    /** Time scale, signs, a notice: nothing is written there. Boxes on the glass. */
    val furniture: List<Box> = emptyList(),
    /** Names and marks of the map, as last rendered. */
    val names: List<LandBox> = emptyList(),
)

internal fun ease(v: Float): Float {
    val u = v.coerceIn(0f, 1f)
    return u * u * (3 - 2 * u)
}
