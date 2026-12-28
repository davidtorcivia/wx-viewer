package zone.disinfo.wx.map.paint

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import zone.disinfo.wx.ui.RadarGrid

/** The wind of one hour over a piece of ground: miles an hour, which way it goes, and the hairs that show it. */
internal object PaintWind {
    /** The server counts wind in half metres a second. */
    const val MPH = 2.23694f / 2
    /** dp over which small unrest is smoothed. */
    private const val SOFT = 4.0

    /** Some tens of milliseconds of work. */
    fun of(ground: AirGround, grid: RadarGrid, near: RadarGrid? = null): AirHour {
        val net = AirNet.of(ground, grid, near, SOFT) ?: return AirHour.nothing(ground)
        val (east, north) = net.layers
        val data = FloatArray(east.size * AirHour.EACH)
        for (o in east.indices) {
            val speed = hypot(east[o], north[o])
            data[o * AirHour.EACH] = speed * MPH
            data[o * AirHour.EACH + 1] = net.deep[o]
            // Down the glass is south.
            data[o * AirHour.EACH + 2] = east[o] / max(speed, 1e-3f)
            data[o * AirHour.EACH + 3] = -north[o] / max(speed, 1e-3f)
        }
        return AirHour(ground, data, PaintHairs.of(ground, data))
    }
}

/**
 * Long hairs along the wind, as a mesh for the chip: [corners] of them, [EACH] bytes a corner, [count] hairs. Each thins to its tail and is pressed at
 * its head; where it blows harder they are longer, broader and closer. Some are ink, and some lift the wash. They belong to the ground: the
 * same square of it always throws the same dice. A hair knows the whole way that it goes in one round, so that it can drift on without new work.
 */
internal class PaintHairs(val data: ByteBuffer, val corners: Int, val count: Int) {
    companion object {
        /** Six halves of a word for the places, then width, strength and dice, see hair.vert. */
        const val EACH = 16
        /** Seconds of one round. */
        const val ROUND = 9f
        /** Of its length and in dp: how far a hair goes in one round. A few dp a second, more where it blows harder. */
        private const val GOES = .28f
        private const val AT_LEAST = 5f
        /** dp of a step along the wind, and about how many from corner to corner. */
        private const val STEP = 2.5f
        private const val PACE = 10f
        /** Less is no wind that has a way. */
        private const val CALM = 4f
        /** dp to the end of what is known. */
        private const val SHORE = 24f
        private const val LEAST = 9
        /** Where the air of two cells goes against each other there is no way. */
        private const val ASTRAY = .35f
        private const val PLACE = 16f
        /** dp of half a width that fill a byte. */
        private const val BROAD = 4f

        /** dp from one square of the dice to the next. */
        fun seed(zoom: Double) = line(zoom, 4.0, 5.2, 6.0, 6.6)
        /** How much longer they are nearer the ground. */
        fun longer(zoom: Double) = line(zoom, 4.0, 1.0, 6.0, 1.35, 9.0, 1.8).toFloat()

        private fun line(x: Double, vararg p: Double): Double {
            var i = 0
            while (i < p.size - 4 && x > p[i + 2]) i += 2
            return p[i + 1] + (p[i + 3] - p[i + 1]) * ((x - p[i]) / (p[i + 2] - p[i])).coerceIn(0.0, 1.0)
        }

        /** [data]: the hour as in [AirHour], miles an hour and the way of the air. */
        fun of(ground: AirGround, data: FloatArray) = Hand(ground, data).draw()
    }

    /** The work on one piece. Places are dp from its corner. */
    private class Hand(private val ground: AirGround, private val data: FloatArray) {
        private val width = ((ground.columns - 1) * AirGround.CELL).toFloat()
        private val height = ((ground.rows - 1) * AirGround.CELL).toFloat()
        private val longer = longer(ground.zoom)
        private val fresh get() = ByteBuffer.allocateDirect(out.capacity() * 2).order(ByteOrder.nativeOrder())
        private var out = ByteBuffer.allocateDirect(1 shl 20).order(ByteOrder.nativeOrder())
        private var count = 0
        private val way = FloatArray(2048)
        private val here = FloatArray(4)

        private fun read(x: Float, y: Float) {
            val fx = (x / AirGround.CELL.toFloat()).coerceIn(0f, ground.columns - 1.001f)
            val fy = (y / AirGround.CELL.toFloat()).coerceIn(0f, ground.rows - 1.001f)
            val i = fx.toInt()
            val j = fy.toInt()
            val u = fx - i
            val v = fy - j
            val a = (j * ground.columns + i) * AirHour.EACH
            val b = a + ground.columns * AirHour.EACH
            for (n in 0 until 4) {
                val above = data[a + n] + (data[a + n + 4] - data[a + n]) * u
                val below = data[b + n] + (data[b + n + 4] - data[b + n]) * u
                here[n] = above + (below - above) * v
            }
        }

        /** From a spot along the air ([side] 1) or against it, [far] dp at most, into [way] from its middle outwards. How many points. */
        private fun go(x0: Float, y0: Float, side: Int, far: Float): Int {
            var x = x0
            var y = y0
            var n = 0
            while ((n + 1) * STEP <= far && n < way.size / 4 - 1) {
                read(x, y)
                val k = hypot(here[2], here[3])
                if (k < ASTRAY || here[1] < SHORE - 2) break
                x += side * here[2] / k * STEP
                y += side * here[3] / k * STEP
                if (x < 0 || y < 0 || x > width || y > height) break
                n++
                val o = way.size / 2 + side * n * 2
                way[o] = x
                way[o + 1] = y
            }
            return n
        }

        private fun corner(first: Int, arc: Float, travel: Float, half: Float, strong: Float, dice: Int) {
            if (out.remaining() < EACH) out = fresh.also { out.flip(); it.put(out) }
            for (part in 0..2) {
                val at = (arc + travel * part / 2) / STEP
                val i = at.toInt()
                val o = first + 2 * i
                val u = at - i
                out.putShort(((way[o] + (way[o + 2] - way[o]) * u - width / 2) * PLACE).roundToInt().toShort())
                out.putShort(((way[o + 1] + (way[o + 3] - way[o + 1]) * u - height / 2) * PLACE).roundToInt().toShort())
            }
            out.put((half / BROAD * 127).let { if (abs(it) < 1) if (it < 0) -1 else 1 else it.roundToInt() }.coerceIn(-127, 127).toByte())
            out.put((strong * 127).roundToInt().coerceIn(-127, 127).toByte())
            out.put(dice.toByte())
            out.put(0)
        }

        /** [broad]: dp at its widest; [strong]: of its ink, below 0 where it lifts. */
        private fun hair(x: Float, y: Float, long: Float, broad: Float, strong: Float, dice: Int) {
            val travel = long * GOES + AT_LEAST
            way[way.size / 2] = x
            way[way.size / 2 + 1] = y
            val before = go(x, y, -1, (long + travel) / 2)
            val after = go(x, y, 1, (long + travel) / 2)
            // Where the way ends early both the hair and what it goes are shorter.
            val part = (before + after) * STEP / (long + travel)
            val l = long * part
            if (l < LEAST * STEP) return
            val first = way.size / 2 - before * 2
            val n = (l / PACE).roundToInt().coerceIn(4, 40)
            for (k in 0..n + 1) {
                // The head turns within a few dp, so it has corners of its own.
                val u = if (k == n + 1) 1f else if (k == n) .95f else .88f * k / (n - 1)
                val half = broad / 2 * u.pow(1.15f) * (if (u > .88f) sqrt((1 - u) / .12f) else 1f) + .10f
                val ink = strong * if (u < .45f) .55f * u / .45f else .55f + .45f * (u - .45f) / .55f
                val arc = u * l * .999f
                if (k == 0) corner(first, arc, travel * part * .999f, half, ink, dice)
                corner(first, arc, travel * part * .999f, half, ink, dice)
                corner(first, arc, travel * part * .999f, -half, ink, dice)
                if (k == n + 1) corner(first, arc, travel * part * .999f, -half, ink, dice)
            }
            count++
        }

        fun draw(): PaintHairs {
            val seed = seed(ground.zoom)
            val x0 = ground.left * AirGround.CELL
            val y0 = ground.top * AirGround.CELL
            for (b in floor(y0 / seed).toLong()..floor((y0 + height) / seed).toLong()) for (a in floor(x0 / seed).toLong()..floor((x0 + width) / seed).toLong()) {
                val x = ((a + dice(a, b, 1)) * seed - x0).toFloat()
                val y = ((b + dice(a, b, 2)) * seed - y0).toFloat()
                if (x < 0 || y < 0 || x > width || y > height) continue
                read(x, y)
                val mph = here[0]
                if (mph < CALM || here[1] < SHORE) continue
                val s = min(1f, (mph - 3) / 36)
                if (dice(a, b, 4) > .24f + .76f * s) continue
                val long = (26 + 150 * s) * longer * (.55f + .8f * dice(a, b, 5))
                val big = dice(a, b, 6)
                val round = (dice(a, b, 8) * 254).toInt() - 127
                hair(x, y, long, (.55f + s) * (if (big > .93f) 2.6f else if (big > .75f) 1.6f else 1f) * sqrt(longer), (.20f + .42f * s) * (if (big > .93f) 1.2f else 1f), round)
                if (dice(a, b, 7) < .30f * s + .05f) hair(x + 3, y + 2, long * .9f, (.7f + 1.3f * s) * sqrt(longer), -.75f, round)
            }
            out.flip()
            val all = ByteBuffer.allocateDirect(out.remaining()).order(ByteOrder.nativeOrder()).put(out)
            all.flip()
            return PaintHairs(all, all.capacity() / EACH, count)
        }
    }
}
