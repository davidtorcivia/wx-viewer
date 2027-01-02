package zone.disinfo.wx.map.paint

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import zone.disinfo.wx.ui.RadarGrid

/**
 * What lies on the paper in place of the rain. A layer is a net of numbers ([AirHour]), a palette ([AirInks]) and at most a few marks of the pen
 * ([PaintHairs]); the paint is the same for all. [minutes]: one of them, and while another comes that one upon it with how much of it is there.
 * Empty until its numbers have come: then the paper is bare.
 */
internal class PaintAir(
    val kind: Kind,
    val minutes: List<Pair<AirMinute, Float>> = emptyList(),
    /** It moves by itself; else it stands still. */
    val blows: Boolean = false,
    val celsius: Boolean = false,
    /** Lightning, over a storm that is read from the scans of the radar and not from [minutes]. */
    val strokes: PaintStrokes? = null,
) {
    /** Whether [other] shows the same numbers; one of them may move and the other stand. */
    fun tells(other: PaintAir?) = other != null && kind == other.kind && celsius == other.celsius && minutes == other.minutes && strokes === other.strokes

    enum class Kind(val inks: AirInks) {
        WIND(AirInks.Wind), WARMTH(AirInks.Warmth), CLOUD(AirInks.Cloud), SNOW(AirInks.Snow), SMOKE(AirInks.Smoke), STORM(AirInks.Storm);

        /** It is made of the scans of the radar. */
        val wet get() = this == STORM
    }
}

/** Strokes of lightning as the chip takes them: [EACH] numbers a stroke, web mercator from [x], [y] and minutes from [time], seconds since 1970. */
internal class PaintStrokes(val x: Double, val y: Double, val time: Long, val data: FloatArray) {
    val count get() = data.size / EACH

    companion object {
        const val EACH = 3
    }
}

/**
 * What was worked out of one hour for one piece of [ground], [EACH] numbers a cell: the number itself, dp to where the numbers end, and two of the
 * layer's own: which way the wind goes, how the warmth rises to the east and to the south for a dp, or whether the ground was asked for at all.
 * [sky]: the picture of a satellite, which is finer than any net.
 */
internal class AirHour(val ground: AirGround, val data: FloatArray, val hairs: PaintHairs? = null, val sky: PaintSky? = null) {
    /** [data] as the chip keeps it. Whoever works out the hour reads it once, so that the thread that paints finds it ready. */
    val packed: ByteBuffer by lazy {
        val halves = ShortArray(data.size) { half(data[it]) }
        ByteBuffer.allocateDirect(data.size * 2).order(ByteOrder.nativeOrder()).also { it.asShortBuffer().put(halves) }
    }

    companion object {
        /** A number in sixteen bits: the nearest there is, the largest where it is larger, and 0 for what is smaller than a 16,000th. */
        fun half(v: Float): Short {
            val bits = v.toRawBits()
            val sign = bits ushr 16 and 0x8000
            val size = (bits and 0x7fffffff) + 0x1000
            return when {
                size < 0x38800000 -> sign
                size >= 0x47800000 -> sign or 0x7bff
                else -> sign or (size - 0x38000000 ushr 13)
            }.toShort()
        }

        const val EACH = 4

        /** An hour that knows nothing here, and that is known too. */
        fun nothing(ground: AirGround) = AirHour(ground, FloatArray(ground.columns * ground.rows * EACH) { if (it % EACH == 1) -AirNet.HORIZON else if (it % EACH == 2) 1f else 0f })
    }
}

/** One minute of a layer: an hour, the next one on the same ground, and how far it is from the one to the other. */
internal data class AirMinute(val a: AirHour, val b: AirHour?, val over: Float) {
    /** How much of this minute another one does not have, 0 to 2. */
    fun apart(other: AirMinute): Float {
        if (a.ground != other.a.ground) return 2f
        fun AirMinute.share(of: AirHour?) = if (of == null) 0f else (if (a === of) 1 - over else 0f) + if (b === of) over else 0f
        return listOfNotNull(a, b, other.a, other.b).distinct().sumOf { abs(share(it) - other.share(it)).toDouble() }.toFloat()
    }
}

/**
 * A piece of the world on which a layer of the air is worked out, nailed to the ground: cells of [CELL] dp at a zoom of [step] halves. So a
 * finger moves the finished picture, and only what lies beyond it is made anew.
 */
internal data class AirGround(val step: Int, val left: Long, val top: Long, val columns: Int, val rows: Int) {
    val zoom get() = step / 2.0
    val world get() = PaintCamera.TILE * 2.0.pow(zoom)
    /** Its middle, dp from the corner of the world. */
    val middleX get() = (left + (columns - 1) / 2.0) * CELL
    val middleY get() = (top + (rows - 1) / 2.0) * CELL

    /** Whether it reaches beyond the glass of [camera] on all sides, at a zoom it was made for. */
    fun serves(camera: PaintCamera) = abs(camera.zoom - zoom) <= STAYS && beyond(camera) >= GUARD

    /** How well it does for [camera]: the more of the glass it covers and the nearer its zoom, the better. */
    fun fits(camera: PaintCamera) = min(beyond(camera), GUARD) - 300 * max(0.0, abs(camera.zoom - zoom) - STAYS)

    /** dp from the rim of the glass to the nearest end of this ground, below 0 where the glass shows more. */
    fun beyond(camera: PaintCamera): Double {
        val (hx, hy) = half(camera, zoom)
        val x = abs(short(camera.x - middleX / world)) * world
        val y = abs(camera.y * world - middleY)
        return min((columns - 1) / 2.0 * CELL - x - hx, (rows - 1) / 2.0 * CELL - y - hy)
    }

    /** dp from the middle of this ground -> dp of the glass from the middle of the map: k cos, k sin, and the shift. */
    fun move(camera: PaintCamera): FloatArray {
        val k = 2.0.pow(camera.zoom - zoom)
        val a = Math.toRadians(camera.bearing)
        val east = short(middleX / world - camera.x) * camera.scale
        val south = (middleY / world - camera.y) * camera.scale
        return floatArrayOf(
            (k * cos(a)).toFloat(), (k * sin(a)).toFloat(),
            (east * cos(a) + south * sin(a)).toFloat(), (south * cos(a) - east * sin(a)).toFloat(),
        )
    }

    /** Units of the ground from the corner of the net of [p] -> place in a texture of this ground: xy + units * zw. */
    fun place(p: PaintPlan): FloatArray {
        val k = world / p.world / CELL
        return floatArrayOf(
            ((short(p.x0 / p.world - left * CELL / world) * world / CELL + .5) / columns).toFloat(), ((p.y0 * k - top + .5) / rows).toFloat(),
            (k / columns).toFloat(), (k / rows).toFloat(),
        )
    }

    companion object {
        const val CELL = 4.0
        /** dp round the glass, and how much of it may be left when the next piece is begun. */
        private const val RIM = 224.0
        private const val GUARD = 120.0
        /** Zooms from its own at which it still serves; more than a quarter, so that a hand that trembles there changes nothing. */
        private const val STAYS = .32

        /** The short way round the world. */
        private fun short(x: Double) = x - round(x)

        private fun half(camera: PaintCamera, zoom: Double): Pair<Double, Double> {
            val a = Math.toRadians(camera.bearing)
            val k = 2.0.pow(camera.zoom - zoom)
            return (abs(cos(a)) * camera.width + abs(sin(a)) * camera.height) / 2 / k to (abs(sin(a)) * camera.width + abs(cos(a)) * camera.height) / 2 / k
        }

        fun around(camera: PaintCamera): AirGround {
            val step = (camera.zoom * 2).roundToInt()
            val (hx, hy) = half(camera, step / 2.0)
            val world = PaintCamera.TILE * 2.0.pow(step / 2.0)
            val left = floor((camera.x * world - hx - RIM) / CELL).toLong()
            val top = floor((camera.y * world - hy - RIM) / CELL).toLong()
            return AirGround(step, left, top, ceil(2 * (hx + RIM) / CELL).toInt() + 2, ceil(2 * (hy + RIM) / CELL).toInt() + 2)
        }
    }
}

/**
 * The server's numbers on the cells of a piece of [ground], without a crease where one of its cells ends: [layers] one after the other, in the
 * server's own steps. [deep]: dp from there to where the numbers end, below 0 beyond; there the nearest number stands.
 */
internal class AirNet(val ground: AirGround, val layers: List<FloatArray>, val deep: FloatArray) {
    /** Between the cells; [x] and [y] in dp from the corner of the ground. */
    fun at(a: FloatArray, x: Float, y: Float): Float {
        val fx = (x / AirGround.CELL.toFloat()).coerceIn(0f, ground.columns - 1.001f)
        val fy = (y / AirGround.CELL.toFloat()).coerceIn(0f, ground.rows - 1.001f)
        val i = fx.toInt()
        val j = fy.toInt()
        val u = fx - i
        val o = j * ground.columns + i
        val above = a[o] + (a[o + 1] - a[o]) * u
        val below = a[o + ground.columns] + (a[o + ground.columns + 1] - a[o + ground.columns]) * u
        return above + (below - above) * (fy - j)
    }

    /** The same with the numbers of [near], a finer sheet of a part of this ground, laid over it; over its rim one goes softly into the other. */
    fun under(near: AirNet?): AirNet {
        if (near == null) return this
        fun there(o: Int) = PaintTimeline.smooth(0f, OVER, near.deep[o])
        return AirNet(
            ground, layers.indices.map { l -> FloatArray(deep.size) { o -> there(o).let { layers[l][o] * (1 - it) + near.layers[l][o] * it } } },
            FloatArray(deep.size) { o -> max(deep[o], near.deep[o]) },
        )
    }

    companion object {
        /** dp over which a finer sheet comes in. */
        private const val OVER = 24f

        /** [near]: a finer sheet of the same hour over a part of it. */
        fun of(ground: AirGround, grid: RadarGrid, near: RadarGrid?, soft: Double): AirNet? {
            val fine = near?.let { of(ground, it, soft) }
            return (of(ground, grid, soft) ?: return fine).under(fine)
        }

        /** How much of each number of the server's row or column goes into one of ours. */
        private class Share(val first: Int, val parts: FloatArray)

        /**
         * [at]: where our cell lies among the server's; [wide]: how many of the server's are smoothed into one. It is the cubic spline where the server's
         * cells are the larger ones, for only that has neither a crease nor a step.
         */
        private fun share(at: Double, wide: Double, count: Int): Share {
            val spread = sqrt(wide * wide + 1 / 3.0)
            val reach = if (wide < .5) 2.0 else 2.6 * spread
            val first = max(0, ceil(at - reach).toInt())
            val last = min(count - 1, floor(at + reach).toInt())
            if (last < first) return Share(0, FloatArray(0))
            val parts = FloatArray(last - first + 1) { n ->
                val d = abs(first + n - at)
                when {
                    wide >= .5 -> exp(-d * d / (2 * spread * spread)) / spread / 2.5066
                    d < 1 -> 2 / 3.0 - d * d * (1 - d / 2)
                    d < 2 -> (2 - d).pow(3) / 6
                    else -> 0.0
                }.toFloat()
            }
            return Share(first, parts)
        }

        /** [soft]: dp over which small unrest is smoothed. Null when nothing of the server's sheet lies on this ground. */
        fun of(ground: AirGround, grid: RadarGrid, soft: Double): AirNet? {
            val m = grid.meta
            val columns = ground.columns
            val rows = ground.rows
            val size = columns * rows
            // dp of one of the server's cells.
            val cell = m.step / 360 * ground.world
            val across = Array(columns) {
                var lon = (ground.left + it) * AirGround.CELL / ground.world
                lon = (lon - floor(lon)) * 360 - 180
                share((lon - m.west) / m.step, soft / cell, m.nx)
            }
            val down = Array(rows) {
                val lat = PaintCamera.lat((ground.top + it) * AirGround.CELL / ground.world)
                share((m.north - lat) / m.step, soft / (cell / cos(Math.toRadians(lat.coerceIn(-80.0, 80.0)))), m.ny)
            }
            val first = down.filter { it.parts.isNotEmpty() }.minOfOrNull { it.first } ?: return null
            val last = down.maxOf { it.first + it.parts.size - 1 }
            val layers = if (m.uv) 2 else 1
            // First along the rows, then along the columns: the numbers, and how much of them is known at all.
            val lines = Array(layers + 1) { FloatArray((last - first + 1) * columns) }
            val planeStride = m.nx * m.ny
            val gridBytes = grid.bytes
            for (r in first..last) {
                val rowBase = (r - first) * columns
                val rNx = r * m.nx
                for (i in 0 until columns) {
                    val s = across[i]
                    val parts = s.parts
                    val at = rNx + s.first
                    var known = 0f
                    var sum0 = 0f
                    var sum1 = 0f
                    for (n in parts.indices) {
                        val a = gridBytes[at + n].toInt()
                        if (a == NOTHING) continue
                        val w = parts[n]
                        if (layers == 2) {
                            val b = gridBytes[at + n + planeStride].toInt()
                            if (b == NOTHING) continue
                            sum1 += w * b
                        }
                        known += w
                        sum0 += w * a
                    }
                    val o = rowBase + i
                    lines[0][o] = sum0
                    if (layers == 2) lines[1][o] = sum1
                    lines[layers][o] = known
                }
            }
            val out = Array(layers + 1) { FloatArray(size) }
            for (j in 0 until rows) {
                val s = down[j]
                for (l in 0..layers) for (n in s.parts.indices) {
                    val from = (s.first + n - first) * columns
                    val part = s.parts[n]
                    for (i in 0 until columns) out[l][j * columns + i] += part * lines[l][from + i]
                }
            }
            val known = out[layers]
            if (known.none { it >= .5f }) return null
            for (o in 0 until size) if (known[o] > .02f) for (l in 0 until layers) out[l][o] /= known[o]
            val deep = deep(known, columns, rows)
            fill(out.take(layers), known, columns, rows)
            return AirNet(ground, out.take(layers), deep)
        }

        private const val NOTHING = -128
        private const val FAR = 1e6f

        /** dp to where [known] falls to a half, twice over the whole ground; [HORIZON] at most, for beyond that no edge is seen. */
        internal fun deep(known: FloatArray, columns: Int, rows: Int): FloatArray {
            fun way(inside: Boolean): FloatArray {
                val d = FloatArray(known.size) { if (known[it] >= .5f == inside) FAR else 0f }
                val straight = AirGround.CELL.toFloat()
                val slant = straight * 1.4142f
                fun step(o: Int, i: Int, j: Int, side: Int) {
                    if (d[o] == 0f) return
                    var least = d[o]
                    if (i - side in 0 until columns) least = min(least, d[o - side] + straight)
                    if (j - side in 0 until rows) {
                        val row = o - side * columns
                        least = min(least, d[row] + straight)
                        if (i > 0) least = min(least, d[row - 1] + slant)
                        if (i < columns - 1) least = min(least, d[row + 1] + slant)
                    }
                    d[o] = least
                }
                for (j in 0 until rows) for (i in 0 until columns) step(j * columns + i, i, j, 1)
                for (j in rows - 1 downTo 0) for (i in columns - 1 downTo 0) step(j * columns + i, i, j, -1)
                return d
            }
            val within = way(true)
            val beyond = way(false)
            return FloatArray(known.size) { (if (known[it] >= .5f) within[it] else -beyond[it]).coerceIn(-HORIZON, HORIZON) }
        }

        const val HORIZON = 240f

        /** Beyond the end of the numbers stands the nearest one, so that a brush can run out over it. */
        private fun fill(layers: List<FloatArray>, known: FloatArray, columns: Int, rows: Int) {
            val queue = IntArray(known.size)
            val done = BooleanArray(known.size) { known[it] > .02f }
            var end = 0
            for (o in known.indices) if (done[o]) queue[end++] = o
            if (end == known.size) return
            var next = 0
            while (next < end) {
                val o = queue[next++]
                val i = o % columns
                val j = o / columns
                for (side in 0 until 4) {
                    val x = i + if (side == 0) 1 else if (side == 1) -1 else 0
                    val y = j + if (side == 2) 1 else if (side == 3) -1 else 0
                    if (x !in 0 until columns || y !in 0 until rows) continue
                    val to = y * columns + x
                    if (done[to]) continue
                    done[to] = true
                    for (l in layers) l[to] = l[o]
                    queue[end++] = to
                }
            }
        }
    }
}

/** A number between 0 and 1 that is always the same for the same square of the ground. */
internal fun dice(a: Long, b: Long, k: Int): Float {
    var h = a * -0x61c8864680b583ebL + b * -0x3d4d51c2d82b14b1L + k * 0x165667b19e3779f9L
    h = (h xor (h ushr 30)) * -0x40a7b892e31b1a47L
    h = (h xor (h ushr 27)) * -0x6b2fb644ecceee15L
    return ((h xor (h ushr 31)) ushr 40).toFloat() / (1 shl 24)
}
