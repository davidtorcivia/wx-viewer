package zone.disinfo.wx.map.paint

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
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
            val speed = sqrt(east[o] * east[o] + north[o] * north[o])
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
        private val SIDES = intArrayOf(1, -1)
        private val STARTS = intArrayOf(1, 1, -1)
        private val ENDS = intArrayOf(1, -1, -1)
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
        /**
         * dp from corner to corner: at most, for a hair between two of them is drawn a little too broad for the chip's work; and less wherever the way
         * bends by [BEND], sines. So the straight winds over a city cost hardly more corners than those of the country.
         */
        const val PACE = 40f
        private const val BEND = .20f
        /** Less is no wind that has a way. */
        private const val CALM = 4f
        /** dp to the end of what is known. */
        private const val SHORE = 24f
        private const val LEAST = 22f
        /** Where the air of two cells goes against each other there is no way. */
        private const val ASTRAY = .35f
        private const val PLACE = 16f
        /** dp of half a width that fill a byte. */
        private const val BROAD = 4f

        /** dp from one square of the dice to the next, adapting cleanly across regional and street zooms. */
        fun seed(zoom: Double) = line(zoom, 4.0, 5.2, 6.0, 6.4, 9.0, 8.2, 11.0, 10.5)
        /** How much longer they are nearer the ground. */
        fun longer(zoom: Double) = line(zoom, 4.0, 1.0, 6.0, 1.35, 9.0, 1.8).toFloat()

        /** dp of a step along the wind. From afar it turns within a few dp, and near the ground not for a hundred. */
        fun step(zoom: Double) = line(zoom, 4.0, 3.0, 9.0, 8.0).toFloat()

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
        private val step = step(ground.zoom)
        /** Eight halves of a word a corner. */
        private var out = ShortArray(1 shl 18)
        private var at = 0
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

        /**
         * From a spot along the air ([side] 1) or against it, [far] dp at most, into [way] from its middle outwards. How many points. Each step goes the
         * way that the air has in its middle.
         */
        private fun go(x0: Float, y0: Float, side: Int, far: Float): Int {
            var x = x0
            var y = y0
            var n = 0
            var lx = 0f
            var ly = 0f
            val most = min((far / step).toInt(), way.size / 4 - 1)
            read(x, y)
            while (n < most) {
                var k = sqrt(here[2] * here[2] + here[3] * here[3])
                if (k < ASTRAY || here[1] < SHORE - 2) break
                val half = side * step / 2 / k
                read(x + here[2] * half, y + here[3] * half)
                k = sqrt(here[2] * here[2] + here[3] * here[3])
                if (k < ASTRAY) break
                val wx = here[2] / k
                val wy = here[3] / k
                // Where two winds meet head on the way would go to and fro on one spot: there it ends.
                if (n > 0 && wx * lx + wy * ly < 0) break
                lx = wx
                ly = wy
                x += side * wx * step
                y += side * wy * step
                if (x < 0 || y < 0 || x > width || y > height) break
                n++
                val o = way.size / 2 + side * n * 2
                way[o] = x
                way[o + 1] = y
                read(x, y)
            }
            return n
        }

        /** [goes]: dp in a round; [broad]: dp at its widest; [strong]: of its ink, below 0 where it lifts. */
        private fun hair(x: Float, y: Float, long: Float, goes: Float, broad: Float, strong: Float, dice: Int) {
            way[way.size / 2] = x
            way[way.size / 2 + 1] = y
            val before = go(x, y, -1, (long + goes) / 2)
            val after = go(x, y, 1, (long + goes) / 2)
            // Where the way ends early both the hair and what it goes are shorter.
            val all = (before + after) * step
            val part = all / (long + goes)
            val l = long * part
            if (l < LEAST) return
            if (out.size < at + (before + after + 3) * 16) out = out.copyOf(out.size * 2)
            val first = way.size / 2 - before * 2
            val last = way.size / 2 + after * 2
            val length = (l * PLACE).roundToInt().toShort()
            val run = (goes * part * PLACE).roundToInt().toShort()
            val half = max(1, (broad / 2 / BROAD * 127).roundToInt()).coerceAtMost(127)
            val ink = (strong * 127).roundToInt().coerceIn(-127, 127) shl 8
            var cx = 0f
            var cy = 0f
            var laid = first
            for (o in first..last step 2) {
                // The way at a corner is that from the point before it to the one after.
                val a = max(first, o - 2)
                val b = min(last, o + 2)
                var wx = way[b] - way[a]
                var wy = way[b + 1] - way[a + 1]
                val k = max(sqrt(wx * wx + wy * wy), 1e-3f)
                wx /= k
                wy /= k
                if (o != first && o != last && abs(cx * wy - cy * wx) < BEND && (o - laid + 2) / 2 * step <= PACE) continue
                cx = wx
                cy = wy
                laid = o
                val px = ((way[o] - width / 2) * PLACE).roundToInt().toShort()
                val py = ((way[o + 1] - height / 2) * PLACE).roundToInt().toShort()
                val arc = ((o - first) / 2 * step * PLACE).roundToInt().toShort()
                val turn = (atan2(wy, wx) / PI.toFloat() * 32767).roundToInt().toShort()
                // Two sides, and at both ends of a hair one of them again, so that nothing is drawn from hair to hair.
                for (side in if (o == first) STARTS else if (o == last) ENDS else SIDES) {
                    out[at] = px
                    out[at + 1] = py
                    out[at + 2] = arc
                    out[at + 3] = length
                    out[at + 4] = run
                    out[at + 5] = turn
                    out[at + 6] = (side * half and 255 or ink).toShort()
                    out[at + 7] = (dice and 255).toShort()
                    at += 8
                }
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
            val all = ByteBuffer.allocateDirect(at * 2).order(ByteOrder.LITTLE_ENDIAN)
            all.asShortBuffer().put(out, 0, at)
            return PaintHairs(all, all.capacity() / EACH, count)
        }
    }
}
