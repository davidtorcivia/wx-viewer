package zone.disinfo.wx.map.paint

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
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
 * same square of it always throws the same dice. The mesh is the whole way of a hair, true to the wind at every bend; the hair is a part of it that
 * runs along, so that it goes far without new work.
 */
internal class PaintHairs(val data: ByteBuffer, val corners: Int, val count: Int) {
    companion object {
        /** Place, how far along the way, how long the hair, how far it runs, its turn; then width, strength and dice, see hair.vert. */
        const val EACH = 16
        /** Seconds of one round. */
        const val ROUND = 4f
        /**
         * How far a hair runs in one round, in parts of the length usual in such a wind and in dp. So all hairs of one wind go equally fast: some
         * ten dp a second in a breeze and fifty and more in a gale; and one in five runs ahead of them, broad and dark, as a gust does.
         */
        private const val GOES = 1.1f
        private const val GUST = 1.5f
        private const val AT_LEAST = 10f
        /** dp of a step along the wind, and how many at most from corner to corner. */
        private const val STEP = 2.5f
        const val PACE = 14f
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

        private fun corner(first: Int, last: Int, arc: Float, long: Float, travel: Float, half: Float, strong: Float, dice: Int) {
            if (out.remaining() < EACH) out = fresh.also { out.flip(); it.put(out) }
            val at = arc / STEP
            val i = at.toInt()
            val o = first + 2 * i
            val u = at - i
            out.putShort(((way[o] + (way[o + 2] - way[o]) * u - width / 2) * PLACE).roundToInt().toShort())
            out.putShort(((way[o + 1] + (way[o + 3] - way[o + 1]) * u - height / 2) * PLACE).roundToInt().toShort())
            for (dp in floatArrayOf(arc, long, travel)) out.putShort((dp * PLACE).roundToInt().toShort())
            // The way at a corner is that from the point before it to the one after.
            val a = max(first, o - 2)
            val b = min(last, o + 4)
            out.putShort((atan2(way[b + 1] - way[a + 1], way[b] - way[a]) / PI.toFloat() * 32767).roundToInt().toShort())
            out.put((half / BROAD * 127).let { if (abs(it) < 1) if (it < 0) -1 else 1 else it.roundToInt() }.coerceIn(-127, 127).toByte())
            out.put((strong * 127).roundToInt().coerceIn(-127, 127).toByte())
            out.put(dice.toByte())
            out.put(0)
        }

        /** [goes]: dp in a round; [broad]: dp at its widest; [strong]: of its ink, below 0 where it lifts. */
        private fun hair(x: Float, y: Float, long: Float, goes: Float, broad: Float, strong: Float, dice: Int) {
            way[way.size / 2] = x
            way[way.size / 2 + 1] = y
            val before = go(x, y, -1, (long + goes) / 2)
            val after = go(x, y, 1, (long + goes) / 2)
            // Where the way ends early both the hair and what it goes are shorter.
            val all = (before + after) * STEP
            val part = all / (long + goes)
            val l = long * part
            if (l < LEAST * STEP) return
            val first = way.size / 2 - before * 2
            val last = way.size / 2 + after * 2
            val n = ceil(all / PACE).toInt()
            for (k in 0..n) {
                val arc = k * all / n * .9999f
                if (k == 0) corner(first, last, arc, l, goes * part, broad / 2, strong, dice)
                corner(first, last, arc, l, goes * part, broad / 2, strong, dice)
                corner(first, last, arc, l, goes * part, -broad / 2, strong, dice)
                if (k == n) corner(first, last, arc, l, goes * part, -broad / 2, strong, dice)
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
                val usual = (26 + 150 * s) * longer
                val long = usual * (.55f + .8f * dice(a, b, 5))
                val big = dice(a, b, 6)
                val gust = big > .8f
                val goes = usual * GOES * (if (gust) GUST else 1f) + AT_LEAST
                val round = (dice(a, b, 8) * 254).toInt() - 127
                hair(x, y, long, goes, (.55f + s) * (if (big > .93f) 2.6f else if (gust) 1.7f else 1f) * sqrt(longer), (.20f + .42f * s) * (if (gust) 1.35f else 1f), round)
                if (dice(a, b, 7) < .30f * s + .05f) hair(x + 3, y + 2, long * .9f, goes, (.7f + 1.3f * s) * sqrt(longer), -.75f, round)
            }
            out.flip()
            val all = ByteBuffer.allocateDirect(out.remaining()).order(ByteOrder.nativeOrder()).put(out)
            all.flip()
            return PaintHairs(all, all.capacity() / EACH, count)
        }
    }
}
