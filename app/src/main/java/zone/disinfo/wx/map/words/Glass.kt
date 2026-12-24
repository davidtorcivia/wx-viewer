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
) {
    fun on(camera: Camera): Box {
        val sx = camera.screenX(x, y)
        val sy = camera.screenY(x, y)
        return Box(sx + left, sy + top, sx + right, sy + bottom)
    }
}

/** What lies on the glass beside the rain's own words. */
data class Surroundings(
    /** Headline, time scale, buttons: nothing is written there. Boxes on the glass. */
    val furniture: List<Box> = emptyList(),
    /** Names and marks of the map, as last rendered. */
    val names: List<LandBox> = emptyList(),
)

/** How much of the land's drawing lies under a box: 0 bare paper, 1 black. */
fun interface LandInk {
    fun under(box: Box): Float

    companion object {
        val NONE = LandInk { 0f }
    }
}

/**
 * Ink counted on a small picture of the map ([perDp] pixels to a dp), by summed areas. [luma] is
 * 0 black to 255 white, row by row.
 */
class PictureInk(
    private val width: Int,
    private val height: Int,
    private val perDp: Float,
    luma: ByteArray,
    paper: Int = 235,
) : LandInk {
    private val sum = FloatArray((width + 1) * (height + 1))

    init {
        require(luma.size >= width * height)
        for (y in 0 until height) {
            var row = 0f
            for (x in 0 until width) {
                val dark = 1f - (luma[y * width + x].toInt() and 255) / paper.toFloat()
                row += if (dark > 0) dark * kotlin.math.sqrt(dark) else 0f
                sum[(y + 1) * (width + 1) + x + 1] = sum[y * (width + 1) + x + 1] + row
            }
        }
    }

    override fun under(box: Box): Float {
        fun at(v: Float, end: Int) = Math.round(v * perDp).coerceIn(0, end)
        val x0 = at(box.left, width)
        val x1 = at(box.right, width)
        val y0 = at(box.top, height)
        val y1 = at(box.bottom, height)
        val n = (x1 - x0) * (y1 - y0)
        if (n <= 0) return 0f
        val w = width + 1
        return (sum[y1 * w + x1] - sum[y0 * w + x1] - sum[y1 * w + x0] + sum[y0 * w + x0]) / n
    }
}

/**
 * Paper the paint engine keeps bare, in dp on the glass, soft at the rim. [strength] 0 paints as if
 * nothing were written there, 1 holds the paint back entirely.
 */
data class PaperBox(
    val x: Float,
    val y: Float,
    val halfWidth: Float,
    val halfHeight: Float,
    val strength: Float,
)

data class BarePaper(val boxes: List<PaperBox>) {
    /** x, y, half width, half height for each of [count] boxes, zeros where there is none. */
    fun places(count: Int): FloatArray =
        FloatArray(count * 4).also { out ->
            boxes.take(count).forEachIndexed { i, b ->
                out[i * 4] = b.x
                out[i * 4 + 1] = b.y
                out[i * 4 + 2] = b.halfWidth
                out[i * 4 + 3] = b.halfHeight
            }
        }

    fun strengths(count: Int): FloatArray =
        FloatArray(count).also { out ->
            boxes.take(count).forEachIndexed { i, b -> out[i] = b.strength }
        }

    companion object {
        /** Never more than this many at once: the headline and the times of the lines. */
        const val MOST = 6
        val NONE = BarePaper(emptyList())
    }
}

internal fun ease(v: Float): Float {
    val u = v.coerceIn(0f, 1f)
    return u * u * (3 - 2 * u)
}
