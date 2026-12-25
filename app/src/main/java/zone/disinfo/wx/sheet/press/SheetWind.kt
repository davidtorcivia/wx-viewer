package zone.disinfo.wx.sheet.press

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * The one wind that everything in a picture hangs in: gusts that come and go, no two alike, all from whole-number chance. Names and numbers are those of press.js: `gustAt`, `near`, `windAt`, `gone`, `rainClock`,
 * `slipAt`, `poseAt`. Time is in seconds; at [TM] every hanger stands where the print has it.
 *
 * It belongs to one thread, and is asked for moments that never go back by more than a moment.
 */
internal class SheetWind(private val land: SheetLand, first: List<Gust>? = land.gusts, private val gap: Double = 27.0, private val pose: Pose? = null) {
    val dir: Double get() = land.dir

    /** Whose wind picks the pose, and from which wind on it is which. */
    class Pose(val x: Double, val at: DoubleArray)

    /** How strong the gusts of this hour are, 0 to 1. */
    var strength = 1.0

    private val gusts = ArrayList(if (land.isCalm) listOf(Gust(-1e6, 0.0, 1.0, 400.0)) else first ?: FIRST)
    /** Gusts before this one are long over. */
    private var past = 0

    fun gustAt(i: Int): Gust {
        if (land.isCalm) return gusts.getOrNull(i) ?: NONE
        while (gusts.size <= i) {
            val n = gusts.size
            val p = gusts[n - 1]
            fun r(s: Int) = Chance.hc(n, 77, s)
            val t = p.at + p.holds + 1.7 + 1.4
            // Now and then a second on its heels; then a long lull, a small forerunner that only the grass and the twigs feel, and the great one.
            if (r(5) < .26) gusts += Gust(t - .6 + .9 * r(2), .40 + .25 * r(1), .4 + 1.2 * r(3), 300 + 90 * r(4))
            val e = gusts[gusts.size - 1]
            val a = e.at + e.holds + 3.1 + 4.2 + 4 * r(6)
            gusts += Gust(a, .16 + .14 * r(7), .15 + .3 * r(8), 270 + 60 * r(4))
            gusts += Gust(a + 1.1 + .9 * r(9), .62 + .34 * r(10), .7 + 2.4 * r(11), 300 + 110 * r(12))
        }
        return gusts[i]
    }

    /** The numbers of the last four gusts that can be felt anywhere at [t]. */
    fun near(t: Double): List<Int> {
        val out = ArrayList<Int>(6)
        var i = past
        while (true) {
            val g = gustAt(i)
            if (g.at >= t + .1) break
            if (g.at + g.holds + 6 > t) out += i else if (out.isEmpty() && i == past && g.at + g.holds + 60 < t) past = i + 1
            i++
        }
        return out.takeLast(4)
    }

    /** Units from the side the wind comes from. */
    private fun gx(x: Double) = if (land.fromLeft) x else land.width - x

    /** The gust as the page feels it: without its beats. [rise]: how long it takes to get there. */
    fun windAt(x: Double, t: Double, lag: Double = 0.0, least: Double = 0.0, rise: Double = .42): Double {
        val s = t - lag
        var w = .27
        for (i in near(t)) {
            val g = gusts[i]
            val u = s - g.at - (gx(x) + 20) / g.pace
            if (u > 0 && g.strength > least) w += strength * g.strength * ss(0.0, rise, u) * (1 - ss(g.holds, g.holds + 1.7, u))
        }
        return w
    }

    /** `gust` of VS, at the marked moment: there its beats against that moment are nought. */
    fun marked(x: Double, lag: Double): Double {
        var w = .27
        for (i in near(TM)) {
            val g = gusts[i]
            val u = TM - lag - g.at - (gx(x) + 20) / g.pace
            if (u <= 0 || u > g.holds + 1.7) continue
            w += strength * g.strength * (ss(0.0, .42, u) * (1 - ss(g.holds, g.holds + 1.7, u)) + .24 * exp(-u * 3) * sin(u * 9) * (1 - ss(.75, .95, u)))
        }
        return w
    }

    /** `slow` of VS at the marked moment. */
    fun markedSlow(x: Double, lag: Double): Double {
        var w = .27
        for (i in near(TM)) {
            val g = gusts[i]
            val u = TM - lag - g.at - (gx(x) + 20) / g.pace
            if (u > 0 && u < g.holds + 1.7) w += strength * g.strength * ss(0.0, .42, u) * (1 - ss(g.holds, g.holds + 1.7, u))
        }
        return w
    }

    /* The wind that has gone by since the marked moment, summed up twenty times a second. Only the last of the sums are kept. */
    private val sums = DoubleArray(KEPT)
    private var known = 0

    /** How much wind has gone by since the marked moment, in seconds of a whole wind. */
    fun gone(t: Double): Double {
        if (t < TM) return t - TM
        val q = abs(t - TM) * 20
        val n = floor(q).toInt()
        while (known < n + 1) {
            sums[(known + 1) % KEPT] = sums[known % KEPT] + windAt(206.0, TM + (known + 1) / 20.0) / 20
            known++
        }
        val a = sums[n % KEPT]
        return a + (sums[(n + 1) % KEPT] - a) * (q - n)
    }

    /** The rain's clock at its [pace]: slower in the lull than in a whole wind. */
    fun rainClock(t: Double, pace: Double): Double = pace * (.62 * (t - TM) + .38 * gone(t))

    private var slipped = TM
    private var asked = 1

    /** When the load slipped last: at the marked moment, then with every great gust that comes at least [gap] seconds after the last. */
    fun slipAt(t: Double): Double {
        while (gustAt(asked).at < t) {
            val g = gusts[asked]
            val a = g.at + .9 + (if (land.fromLeft) 113 else 299) / g.pace
            if (a > t) break
            if (g.strength > .6 && a > slipped + gap) slipped = a
            asked++
        }
        return slipped
    }

    /** Which pose is up on the beat [tb]. A forerunner stirs the grass, not her. */
    fun poseAt(tb: Double): Int {
        val p = pose ?: return 0
        val w = windAt(p.x, tb, .20, .31, .95)
        return p.at.indexOfFirst { w > it }.let { if (it < 0) p.at.size else it }
    }

    companion object {
        /** The marked moment, at which the living picture begins and at which it stands where nothing may move. */
        const val TM = 10.0
        const val BEAT = 15
        private const val KEPT = 256
        private val NONE = Gust(1e9, 0.0, 1.0, 400.0)
        private val FIRST = listOf(Gust(TM - 3.7, .73, 4.0, 320.0), Gust(19.2, .24, .25, 300.0), Gust(20.7, .88, 1.9, 310.0))

        /** The beat on which [t] falls. */
        fun beat(t: Double): Double = TM + floor((t - TM) * BEAT + .001) / BEAT
    }
}
