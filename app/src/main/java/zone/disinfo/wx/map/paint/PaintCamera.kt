package zone.disinfo.wx.map.paint

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * What the map shows: its middle in web mercator (0 to 1, y to the south), MapLibre's zoom (tiles of 512 dp), its size in
 * dp, and the bearing in degrees, clockwise. The map never tilts.
 */
data class PaintCamera(val x: Double, val y: Double, val zoom: Double, val width: Float, val height: Float, val bearing: Double = 0.0) {
    /** dp to one whole width of the world. */
    val scale: Double get() = TILE * 2.0.pow(zoom)

    /** The same ground to the eye, also on another size of the glass. */
    fun stands(o: PaintCamera) =
        abs(x - o.x) * scale < .5 && abs(y - o.y) * scale < .5 && abs(zoom - o.zoom) < 1e-3 && abs(Math.IEEEremainder(bearing - o.bearing, 360.0)) < .1

    companion object {
        const val TILE = 512.0

        fun at(lat: Double, lon: Double, zoom: Double, width: Float, height: Float, bearing: Double = 0.0) =
            PaintCamera((lon + 180) / 360, (1 - asinh(tan(Math.toRadians(lat))) / PI) / 2, zoom, width, height, bearing)

        /** MapLibre's target stands in the middle of what the [left], [top], [right] and [bottom] padding (dp) leave free. */
        fun padded(lat: Double, lon: Double, zoom: Double, width: Float, height: Float, bearing: Double, left: Double, top: Double, right: Double, bottom: Double): PaintCamera {
            val c = at(lat, lon, zoom, width, height, bearing)
            val dx = (right - left) / 2
            val dy = (bottom - top) / 2
            val a = Math.toRadians(bearing)
            return c.copy(x = c.x + (dx * cos(a) - dy * sin(a)) / c.scale, y = c.y + (dx * sin(a) + dy * cos(a)) / c.scale)
        }

        /**
         * The camera of the map as it stands this very moment. MapLibreMap.getCameraPosition only remembers one, and under a finger that is the camera
         * of the picture before; what [zoom] and [places] come from must be asked of the map itself. [width] and [height]: the view in dp. [places]:
         * of spots of the glass (x and y in turn, dp from its corner) it writes the latitudes and longitudes.
         *
         * MapLibre reckons with whole dp, rounded up, and draws them over the whole view; so does this camera. Padding needs no word: the middle of the
         * glass is asked, not the target.
         */
        fun live(width: Float, height: Float, zoom: Double, places: (DoubleArray, DoubleArray) -> Unit): PaintCamera {
            val w = ceil(width)
            val h = ceil(height)
            val arm = min(w, h) / 2.0
            val found = DoubleArray(4)
            places(doubleArrayOf(w / 2.0, h / 2.0, w / 2.0 + arm, h / 2.0), found)
            val c = at(found[0], found[1], zoom, w, h)
            val beside = at(found[2], found[3], zoom, w, h)
            // Between the two the world may begin anew.
            val east = (beside.x - c.x).let { it - Math.rint(it) }
            val turn = Math.toDegrees(atan2(beside.y - c.y, east))
            return if (abs(turn) < STRAIGHT) c else c.copy(bearing = turn)
        }

        /** Degrees; less is only the end of the numbers, a hundred thousandth of a dp at the rim. */
        private const val STRAIGHT = 1e-6

        fun lat(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))
    }
}

/**
 * Where everything lies in one picture. A unit is 1 dp at the last whole zoom, so that all noise can belong to the ground.
 * The net is a coarse north-up grid nailed to the ground; the rain is worked out on it. All large numbers stay here in
 * doubles: the chip only sees distances from the corner of the net, and places in the paper after whole rounds are gone.
 */
internal class PaintPlan(val camera: PaintCamera, val rim: Float = MARGIN) {
    val whole = floor(camera.zoom).toInt()
    /** Between two whole zooms, 0 to 1. */
    val between = (camera.zoom - whole).toFloat()
    /** dp of one unit, 1 to 2. */
    val unit = 2.0.pow(camera.zoom - whole)
    /** Units to one whole width of the world. */
    val world = PaintCamera.TILE * 2.0.pow(whole)
    val near = near(camera.zoom)
    val calm = calm(camera.zoom)
    /** dp over which steepness is measured. */
    val reach = 5 + 19 * near
    private val turn = Math.toRadians(camera.bearing)
    val cos = cos(turn)
    val sin = sin(turn)
    /** The picture is larger than the map by its [rim] on each side, so that it can be moved while the next one is painted. */
    val width = camera.width + 2 * rim
    val height = camera.height + 2 * rim
    private val left: Long
    private val top: Long
    val columns: Int
    val rows: Int

    init {
        val more = reach / unit + 3 * CELL
        val hx = (abs(cos) * width + abs(sin) * height) / 2 / unit + more
        val hy = (abs(sin) * width + abs(cos) * height) / 2 / unit + more
        left = floor((camera.x * world - hx) / CELL).toLong()
        top = floor((camera.y * world - hy) / CELL).toLong()
        // Rounded up, so that a finger that turns the map does not ask for new pictures every time.
        columns = (ceil(2 * hx / CELL).toInt() + 2 + STEP) / STEP * STEP
        rows = (ceil(2 * hy / CELL).toInt() + 2 + STEP) / STEP * STEP
    }

    /** The corner of the net, units. */
    val x0 = left.toDouble() * CELL
    val y0 = top.toDouble() * CELL
    /** The middle of the map from there, units. */
    val middleX = camera.x * world - x0
    val middleY = camera.y * world - y0
    val halfColumns = columns / 2
    val halfRows = rows / 2
    private val slope = PI * (1 - 2 * (y0 + halfRows * CELL) / world)
    val lon = (x0 + halfColumns * CELL) / world * 360 - 180
    val lat = Math.toDegrees(atan(sinh(slope)))
    /** Units -> degrees from the middle of the net, see field.frag. */
    val sky = floatArrayOf((360 / world).toFloat(), (-2 * PI / world).toFloat(), sinh(slope).toFloat(), cosh(slope).toFloat())
    val metres = EARTH * cos(Math.toRadians(PaintCamera.lat(camera.y))) / camera.scale
    /** dp an edge may stray from the truth: 1 km or 14 dp, whichever is less. */
    val stray = min(14.0, 1000 / metres).toFloat()
    /** Units of the ground for a degree, east and south, at the middle of the net. */
    val unitsEast = (world / 360).toFloat()
    val unitsSouth = (world / 360 / cos(Math.toRadians(lat))).toFloat()

    /** The corner in the paper's own rounds of [ROUND] units; every noise of the shaders repeats in that. */
    val paperX = x0.mod(ROUND).toFloat()
    val paperY = y0.mod(ROUND).toFloat()

    /** Degrees from the net's middle, east and south -> place in a picture that covers these degrees: xy + p * zw. */
    fun place(west: Double, south: Double, east: Double, north: Double) = floatArrayOf(
        ((lon - west) / (east - west)).toFloat(), ((north - lat) / (north - south)).toFloat(), (1 / (east - west)).toFloat(), (1 / (north - south)).toFloat(),
    )

    /** Window (0 to 1, y up) -> units from the middle of the map, east and south, as 2 x 2. */
    val spread = floatArrayOf(
        (cos * camera.width / unit).toFloat(), (sin * camera.height / unit).toFloat(), (sin * camera.width / unit).toFloat(), (-cos * camera.height / unit).toFloat(),
    )

    /** The same for the painted picture with its rim. */
    val sheet = floatArrayOf(
        (cos * width / unit).toFloat(), (sin * height / unit).toFloat(), (sin * width / unit).toFloat(), (-cos * height / unit).toFloat(),
    )

    /**
     * Lines that slant up and lines that slant down go over the ground every [gap] units, counted from the corner of the world: how far the
     * middle of the map lies beyond the last of each.
     */
    fun past(gap: Double) = floatArrayOf(
        ((camera.x + camera.y) * world / sqrt(2.0)).mod(gap).toFloat(), ((camera.x - camera.y) * world / sqrt(2.0)).mod(gap).toFloat(),
    )

    /** dp of the picture (x right, y down, from the middle) -> units from the net's corner: cos, sin, and the middle. */
    val turned = floatArrayOf((cos / unit).toFloat(), (sin / unit).toFloat(), middleX.toFloat(), middleY.toFloat())

    /** How much coarser than the scan's cells ([degrees] high) the brush reads, in halvings: from afar it must not flicker between cells. */
    fun coarse(degrees: Double): Float = kotlin.math.log2(BRUSH / (degrees * unitsSouth * unit)).coerceAtLeast(0.0).toFloat()

    /** Two pictures with the same net can share what is worked out on it. */
    fun sameNet(o: PaintPlan) = whole == o.whole && left == o.left && top == o.top && columns == o.columns && rows == o.rows

    /** Squares of the ground of [size] units for the pen's marks: number of the first (x, y) wrapped for the dice, how many (x, y), its place from the net's corner (x, y). */
    fun squares(size: Double): Squares {
        val fx = floor(x0 / size)
        val fy = floor(y0 / size)
        return Squares(
            fx.mod(65536.0).toInt(), fy.mod(65536.0).toInt(), ceil(CELL * columns / size).toInt() + 1, ceil(CELL * rows / size).toInt() + 1,
            (fx * size - x0).toFloat(), (fy * size - y0).toFloat(), size.toFloat(),
        )
    }

    data class Squares(val firstX: Int, val firstY: Int, val across: Int, val down: Int, val x: Float, val y: Float, val size: Float)

    companion object {
        /** Units of one cell of the net: 2 to 4 dp. */
        const val CELL = 2.0
        const val MARGIN = 16f
        /** The rim of a picture that a finger may take along for a good way before another is needed: no wider than an [AirGround] surely reaches. */
        const val ROAM = 104f
        const val ROUND = 32768.0
        private const val STEP = 16
        private const val BRUSH = 3.0
        private const val EARTH = 40_075_016.686

        /** dp a second: faster no storm runs over the glass while it plays. So it takes some ten seconds to cross a phone, at every zoom. */
        const val GLASS = 42.0

        /**
         * Seconds of weather in one second while it plays, at most. From afar three hours in a quarter of a minute, as the old radar ran;
         * the closer, the slower. What the eye sees is the way over the glass, and that sets the real [pace].
         */
        fun rate(zoom: Double) = (340 * 2.0.pow(-.62 * (zoom - 9.4))).coerceIn(48.0, 800.0)

        /** Seconds of weather in one second while it plays, where the rain goes [drift] dp in a second of weather. */
        fun pace(zoom: Double, drift: Double): Double = rate(zoom).let { if (drift * it > GLASS) GLASS / drift else it }

        /**
         * Minutes of weather in which a cloud of pigment or a stroke of the pen comes and goes, for a whole zoom: so long that it
         * lasts [ROUNDS] seconds before the eye while a usual storm plays. The wind of the hour may not count, or all marks would jump with it.
         */
        fun round(whole: Int) = ROUNDS * pace(whole.toDouble(), USUAL * PaintCamera.TILE * 2.0.pow(whole) / (EARTH * .79)) / 60

        private const val ROUNDS = 2.2
        /** Metres a second. */
        private const val USUAL = 25.0

        /** 0 the country and the city, 1 the street: what is painted broader and quieter close by. Without a step. */
        fun near(zoom: Double): Float = when {
            zoom <= 9.4 -> 0.0
            zoom < 12.2 -> .45 * (zoom - 9.4) / 2.8
            else -> min(1.0, .45 + .55 * (zoom - 12.2) / 3.2)
        }.toFloat()

        /**
         * How calm the paint is. Close by there is one clear shore with a dark rim, flat washes and few steps; the paper's grain, clouds of pigment
         * and marks of the pen stay weaker than the step from one wash to the next, or they would look like noise over the rain.
         */
        fun calm(zoom: Double) = ((zoom - 9.6) / 1.8).coerceIn(0.0, 1.0).toFloat()

        /** How thick all paint lies: thicker from afar, where the eye has only small patches of it. */
        fun gain(zoom: Double) = line(zoom, 2.0, 1.55, 5.3, 1.5, 7.0, 1.42, 9.4, 1.25, 12.0, 1.2, 15.4, 1.28)

        /** How much of that snow and ice get: they cover far more ground than heavy rain. */
        fun cool(zoom: Double) = line(zoom, 5.3, .80, 7.0, .86, 9.4, 1.0)

        /** Straight lines through the points x, y, x, y ... */
        private fun line(x: Double, vararg p: Double): Float {
            var i = 0
            while (i < p.size - 4 && x > p[i + 2]) i += 2
            return (p[i + 1] + (p[i + 3] - p[i + 1]) * ((x - p[i]) / (p[i + 2] - p[i])).coerceIn(0.0, 1.0)).toFloat()
        }

        /**
         * A picture painted for [from] stands in for one of [to]: window (0 to 1, y up) -> picture (0 to 1, y up), as 2 x 2 and
         * a shift. The picture has its [rim].
         */
        fun fit(to: PaintCamera, from: PaintCamera, rim: Float = MARGIN): FloatArray {
            val k = from.scale / to.scale
            val a = Math.toRadians(to.bearing - from.bearing)
            val b = Math.toRadians(from.bearing)
            val w = (from.width + 2 * rim).toDouble()
            val h = (from.height + 2 * rim).toDouble()
            var ex = to.x - from.x
            ex -= Math.rint(ex)
            val ey = to.y - from.y
            // The middle of the window in the picture, dp, y down.
            val mx = (ex * cos(b) + ey * sin(b)) * from.scale
            val my = (ey * cos(b) - ex * sin(b)) * from.scale
            val c = cos(a) * k
            val s = sin(a) * k
            // dp in the window: (u - 1/2) * width, (1/2 - v) * height
            val xu = c * to.width / w
            val xv = s * to.height / w
            val yu = -s * to.width / h
            val yv = c * to.height / h
            return floatArrayOf(
                xu.toFloat(), xv.toFloat(), yu.toFloat(), yv.toFloat(),
                (.5 + mx / w - (xu + xv) / 2).toFloat(), (.5 - my / h - (yu + yv) / 2).toFloat(),
            )
        }

        /** Whether the picture still fills the window. */
        fun fills(fit: FloatArray): Boolean = (0..3).all { n ->
            val u = n % 2f
            val v = (n / 2).toFloat()
            fit[4] + fit[0] * u + fit[1] * v in 0f..1f && fit[5] + fit[2] * u + fit[3] * v in 0f..1f
        }
    }
}
