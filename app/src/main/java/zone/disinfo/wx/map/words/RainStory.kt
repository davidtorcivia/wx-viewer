package zone.disinfo.wx.map.words

import kotlin.math.floor
import zone.disinfo.wx.data.PrecipKind

/**
 * What the rain does at one place, from the first known minute to the last, as a few spells.
 *
 * It is told once for the whole span and then only looked up, so scrubbing back and forth always
 * says the same, and a strength trembling about a step cannot make the words tremble: a step is
 * reached at its own strength but left only [HOLD] below it, and spells too short to matter are
 * taken into their neighbours.
 */
class RainStory
private constructor(
    val from: Long,
    val until: Long,
    val lastScan: Long,
    private val step: ByteArray,
    private val kinds: Array<PrecipKind>,
) {
    data class Spell(val from: Long, val until: Long, val step: Int, val kind: PrecipKind)

    val spells: List<Spell>

    init {
        val out = ArrayList<Spell>()
        var a = 0
        for (i in 1..step.size) if (i == step.size || !same(i, a)) {
            out +=
                Spell(
                    from + a * TICK,
                    if (i == step.size) until else from + i * TICK,
                    step[a].toInt(),
                    kinds[a],
                )
            a = i
        }
        spells = out
    }

    private fun same(i: Int, j: Int) =
        step[i] == step[j] && (step[i] < RainSteps.LIGHT || kinds[i] == kinds[j])

    /** The spell at the end of the shown minute, so that no change is ever named "now". */
    fun at(shown: Long): Int {
        val end = Math.floorDiv(shown, PlaceClock.MINUTE) * PlaceClock.MINUTE + 59_999
        if (spells.isEmpty() || end < from || shown > until) return -1
        return spells.indexOfFirst { end < it.until }.let { if (it < 0) spells.lastIndex else it }
    }

    companion object {
        const val UNKNOWN = -1
        const val TICK = 15_000L
        const val HOLD = .15f
        private const val SHORT = 8 // ticks: two minutes
        private const val LULL = 16 // four dry minutes within rain are no end of it

        /** [x], [y] web mercator 0..1. */
        fun of(rain: RainOverTime, x: Double, y: Double): RainStory {
            val n = ((rain.until - rain.from) / TICK).toInt().coerceIn(0, 60 * 60) + 1
            val r = 1.0 / World.km(y)
            // The middle one of nine readings within a kilometre: one cell is not the weather.
            val near = FloatArray(9)
            return of(rain.from, rain.until, rain.lastScan, n) { t, out ->
                var known = 0
                for (j in -1..1) for (i in -1..1) {
                    val d = if (i != 0 && j != 0) .7 * r else r
                    val v = rain.strength(x + i * d, y + j * d, t)
                    if (!v.isNaN()) near[known++] = v
                }
                if (known < 5) Float.NaN
                else {
                    java.util.Arrays.sort(near, 0, known)
                    out[0] = rain.kind(x, y, t)
                    near[known / 2]
                }
            }
        }

        internal fun of(
            from: Long,
            until: Long,
            lastScan: Long,
            n: Int,
            read: (Long, Array<PrecipKind>) -> Float,
        ): RainStory {
            val step = ByteArray(n)
            val kinds = Array(n) { PrecipKind.RAIN }
            val kind = arrayOf(PrecipKind.RAIN)
            var now = UNKNOWN
            for (i in 0 until n) {
                val v = read(from + i * TICK, kind)
                now =
                    when {
                        v.isNaN() -> UNKNOWN
                        now == UNKNOWN || v >= now + 1 -> floor(v).toInt().coerceIn(0, 4)
                        v < now - HOLD -> floor(v + HOLD).toInt().coerceIn(0, 4)
                        else -> now
                    }
                step[i] = now.toByte()
                kinds[i] = kind[0]
            }
            settle(step, from, lastScan)
            settleKinds(step, kinds)
            return RainStory(from, until, lastScan, step, kinds)
        }

        private fun settle(step: ByteArray, from: Long, lastScan: Long) {
            while (true) {
                var a = 0
                var best = -1
                var bestLength = Int.MAX_VALUE
                var end = 0
                for (i in 1..step.size) if (i == step.size || step[i] != step[a]) {
                    val inside = a > 0 && i < step.size
                    val known =
                        inside && step[a] >= 0 && step[a - 1] >= 0 && step[i] >= 0
                    val limit = if (step[a].toInt() == 0) LULL else SHORT
                    if (known && i - a < limit && i - a < bestLength) {
                        best = a
                        end = i
                        bestLength = i - a
                    }
                    a = i
                }
                if (best < 0) return
                val before = step[best - 1]
                val after = step[end]
                val here = step[best]
                // A flare or a lull goes to the nearer of its neighbours; a stair on the way up or
                // down keeps the minute in which the last stair is reached.
                val to =
                    when {
                        here > before && here > after -> maxOf(before, after)
                        here < before && here < after -> minOf(before, after)
                        else -> before
                    }
                step.fill(to, best, end)
            }
        }

        private fun settleKinds(step: ByteArray, kinds: Array<PrecipKind>) {
            // Within one stretch of rain a kind shorter than two minutes is a flaw of the picture.
            var a = 0
            for (i in 1..step.size) {
                val cut =
                    i == step.size || (step[i] > 0) != (step[a] > 0) || kinds[i] != kinds[a]
                if (!cut) continue
                val touches = a > 0 && step[a - 1] > 0
                if (step[a] > 0 && i - a < SHORT && touches) kinds.fill(kinds[a - 1], a, i)
                a = i
            }
        }
    }
}
