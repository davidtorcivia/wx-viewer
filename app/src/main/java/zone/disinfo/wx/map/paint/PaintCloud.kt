package zone.disinfo.wx.map.paint

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import zone.disinfo.wx.ui.RadarBounds
import zone.disinfo.wx.ui.RadarPixels

/**
 * The tops of the clouds at one [time], as the server cuts them from the pictures of the satellites: three bytes a dot, how high (0 clear, 255 not seen),
 * how much of it is cloud, and how warm (see [warm], 255 not seen). [way]: how they went there from the picture before, three bytes a dot as with the radar,
 * null where that is not known; [cell]: degrees of its cells.
 */
internal class CloudSheet(val time: Long, val tops: RadarPixels, val way: RadarPixels?, val cell: Double = PaintCloud.CELL) {
    val bounds: RadarBounds = requireNotNull(tops.bounds)

    init { require(tops.channels == 3) }

    /** How much of the sky is cloud, summed from the north-west corner, and how many dots were seen: so any square is read with four of them. */
    private val sums by lazy {
        val w = tops.width + 1
        val cloud = IntArray(w * (tops.height + 1))
        val seen = IntArray(cloud.size)
        for (j in 1..tops.height) for (i in 1 until w) {
            val o = ((j - 1) * tops.width + i - 1) * 3
            val known = tops.pixels[o].toInt() and 255 != UNSEEN
            cloud[j * w + i] = cloud[j * w + i - 1] + cloud[(j - 1) * w + i] - cloud[(j - 1) * w + i - 1] + if (known) tops.pixels[o + 1].toInt() and 255 else 0
            seen[j * w + i] = seen[j * w + i - 1] + seen[(j - 1) * w + i] - seen[(j - 1) * w + i - 1] + if (known) 1 else 0
        }
        cloud to seen
    }

    /** Percent of the sky that is cloud for whoever stands there and looks round; null where the satellites do not look, or it was not asked for. */
    fun share(lon: Double, lat: Double): Double? {
        if (lon <= bounds.west || lon >= bounds.east || lat <= bounds.south || lat >= bounds.north) return null
        val across = tops.width / (bounds.east - bounds.west)
        val down = tops.height / (bounds.north - bounds.south)
        // At least the dot in which the place lies.
        val i = ((lon - bounds.west) * across).toInt().coerceIn(0, tops.width - 1)
        val j = ((bounds.north - lat) * down).toInt().coerceIn(0, tops.height - 1)
        val i0 = ((lon - AROUND * 1.3 - bounds.west) * across).roundToInt().coerceIn(0, i)
        val i1 = ((lon + AROUND * 1.3 - bounds.west) * across).roundToInt().coerceIn(i + 1, tops.width)
        val j0 = ((bounds.north - lat - AROUND) * down).roundToInt().coerceIn(0, j)
        val j1 = ((bounds.north - lat + AROUND) * down).roundToInt().coerceIn(j + 1, tops.height)
        val w = tops.width + 1
        fun of(a: IntArray) = a[j1 * w + i1] - a[j0 * w + i1] - a[j1 * w + i0] + a[j0 * w + i0]
        val (cloud, seen) = sums
        val known = of(seen)
        if (known < max(1, (i1 - i0) * (j1 - j0) / 2)) return null
        return of(cloud) / 2.55 / known
    }

    /** How much ink lies there, 0 where it is clear, null where it is not known: the law of `sky.frag` without its folds. */
    fun ink(lon: Double, lat: Double): Double? {
        val i = ((lon - bounds.west) / (bounds.east - bounds.west) * tops.width).toInt()
        val j = ((bounds.north - lat) / (bounds.north - bounds.south) * tops.height).toInt()
        if (lon < bounds.west || lat > bounds.north || i >= tops.width || j >= tops.height || tops.value(i, j) == UNSEEN) return null
        if (tops.value(i, j, 1) < 128) return .0
        return .33 + .56 * PaintTimeline.smooth(0f, 1f, (287 - warm(tops.value(i, j, 2)).toFloat()) / 61).toDouble().pow(.9)
    }

    companion object {
        const val UNSEEN = 255
        /** Degrees to each side that count as the sky over a place: some ten miles. */
        private const val AROUND = .15

        /** Kelvin. */
        fun warm(byte: Int) = 180 + byte * .6
    }
}

/** What the chip gets of a [CloudSheet]: four bytes a dot, share of cloud, how warm, the same smoothed, 255 where it was seen. */
internal class PaintSky(val time: Long, val width: Int, val height: Int, val bytes: ByteArray, val bounds: RadarBounds, val way: RadarPixels?, val cell: Double)

/** The clouds of one picture over a piece of ground. */
internal object PaintCloud {
    /** dp over which the warmth about a cloud is smoothed: what stands out from that is a fold. */
    private const val ABOUT = 9.0
    /** Kelvin that stand where nothing was seen: what the ground often has. */
    private const val PLAIN = 167

    fun of(ground: AirGround, sheet: CloudSheet): AirHour {
        val t = sheet.tops
        val b = sheet.bounds
        val size = t.width * t.height
        val warm = FloatArray(size) { t.pixels[it * 3 + 2].toInt().and(255).let { k -> if (k == CloudSheet.UNSEEN) PLAIN else k }.toFloat() }
        val cell = (b.east - b.west) / t.width / 360 * ground.world
        val soft = warm.copyOf()
        blur(soft, t.width, t.height, ABOUT / cell)
        val bytes = ByteArray(size * 4)
        for (o in 0 until size) {
            val seen = t.pixels[o * 3].toInt() and 255 != CloudSheet.UNSEEN
            bytes[o * 4] = if (seen) t.pixels[o * 3 + 1] else 0
            bytes[o * 4 + 1] = warm[o].toInt().toByte()
            bytes[o * 4 + 2] = soft[o].roundToInt().toByte()
            bytes[o * 4 + 3] = if (seen) -1 else 0
        }
        return AirHour(ground, known(ground, sheet), sky = PaintSky(sheet.time, t.width, t.height, bytes, b, sheet.way, sheet.cell))
    }

    /** For each cell of the ground: nothing, dp to where the satellites do not look, whether it was asked for, nothing. */
    private fun known(ground: AirGround, sheet: CloudSheet): FloatArray {
        val b = sheet.bounds
        val t = sheet.tops
        val seen = FloatArray(ground.columns * ground.rows)
        val asked = BooleanArray(seen.size)
        val across = IntArray(ground.columns) {
            val x = (ground.left + it) * AirGround.CELL / ground.world
            Math.floor(((x - Math.floor(x)) * 360 - 180 - b.west) / (b.east - b.west) * t.width).toInt()
        }
        for (j in 0 until ground.rows) {
            val lat = PaintCamera.lat((ground.top + j) * AirGround.CELL / ground.world)
            val row = Math.floor((b.north - lat) / (b.north - b.south) * t.height).toInt()
            for (i in 0 until ground.columns) {
                val o = j * ground.columns + i
                val column = across[i]
                val inside = column in 0 until t.width && row in 0 until t.height
                // Beyond what was cut out more may lie, or the satellites' sheet ends there: that is known too.
                val lon = b.west + (column + .5) * (b.east - b.west) / t.width
                asked[o] = inside || lon < WHOLE.west || lon > WHOLE.east || lat < WHOLE.south || lat > WHOLE.north
                seen[o] = if (!inside && !asked[o]) 1f else if (inside && t.value(column, row) != CloudSheet.UNSEEN) 1f else 0f
            }
        }
        val deep = AirNet.deep(seen, ground.columns, ground.rows)
        return FloatArray(seen.size * AirHour.EACH) {
            val o = it / AirHour.EACH
            when (it % AirHour.EACH) { 1 -> deep[o]; 2 -> if (asked[o]) 1f else 0f; else -> 0f }
        }
    }

    /** Degrees of one of the satellites' cells on the server's sheet. */
    const val CELL = .025

    /** What the server's satellites see at all. */
    val WHOLE = RadarBounds(-134.0, 21.0, -61.0, 53.0)

    /** As through ground glass, [wide] cells: three times the mean of a run of cells is all but the bell curve, and costs the same for any width. */
    internal fun blur(a: FloatArray, columns: Int, rows: Int, wide: Double) {
        // The run is as long as it must be, so its last cells count only in part.
        val square = wide * wide / 3
        val reach = ((Math.sqrt(12 * square + 1) - 1) / 2).toInt()
        val part = ((2 * reach + 1) * (square - reach * (reach + 1) / 3.0) / (2 * ((reach + 1.0) * (reach + 1) - square))).toFloat()
        val all = 2 * reach + 1 + 2 * part
        val line = FloatArray(max(columns, rows))
        fun smooth(first: Int, step: Int, count: Int) {
            fun at(n: Int) = a[first + n.coerceIn(0, count - 1) * step]
            var sum = 0f
            for (n in -reach..reach) sum += at(n)
            for (n in 0 until count) {
                line[n] = (sum + part * (at(n - reach - 1) + at(n + reach + 1))) / all
                sum += at(n + reach + 1) - at(n - reach)
            }
            for (n in 0 until count) a[first + n * step] = line[n]
        }
        repeat(3) {
            for (j in 0 until rows) smooth(j * columns, 1, columns)
            for (i in 0 until columns) smooth(i, columns, rows)
        }
    }
}
