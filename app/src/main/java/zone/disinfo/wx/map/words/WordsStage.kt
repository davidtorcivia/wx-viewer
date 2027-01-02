package zone.disinfo.wx.map.words

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Cuts of the burin that belong to one line: closed outlines, [count] cuts of [CORNERS] corners
 * each, x and y in turn, dp on the glass.
 */
class Cuts(val color: Int, val alpha: Float, val outline: FloatArray, val count: Int) {
    companion object {
        const val STEPS = 6
        const val CORNERS = 2 * (STEPS + 1)
    }
}

/** What the weather is at a spot that a finger touched: a dot there, and [figure] beside it. */
data class Reading(val x: Double, val y: Double, val figure: Figure, val color: Int)

/** The dot of a [Reading] on the glass, dp. */
data class Dot(val x: Float, val y: Float, val color: Int, val alpha: Float)

/** All that is drawn at one moment. Never changed once made. */
data class WordsFrame(
    val cuts: List<Cuts>,
    val letters: List<Letter>,
    /** Boxes of the times that can be seen, for tests and for the finger. */
    val times: List<Box>,
    /** Something still fades: draw again. Otherwise nothing changes by itself. */
    val moving: Boolean,
    val dot: Dot? = null,
    /** The box of the reading beside [dot]. */
    val reading: Box? = null,
) {
    companion object {
        val NONE = WordsFrame(emptyList(), emptyList(), emptyList(), false)
    }
}

/**
 * Shows the planned lines. A line is fixed to the land and only fades: up when its hour comes into
 * reach, away as the front arrives, and away by itself as its time comes too near to anything it
 * must not touch, so that nothing ever lies upon a word, not even for a moment.
 */
class WordsStage {
    private class Shown(var line: ArrivalLine, var presence: Float, var leaving: Boolean)

    private val shown = ArrayList<Shown>()
    private var wall = 0L
    private var sideOf: Pair<Double, Double>? = null
    private var side = 0

    /** Take a new plan. Lines that did not move simply stay. */
    fun take(plan: LinesPlan) {
        val left = plan.lines.toMutableList()
        for (s in shown) {
            if (s.leaving) continue
            val old = s.line
            val same = left.firstOrNull { it.at == old.at && it.step == old.step && alike(it, old) }
            if (same != null) {
                s.line = same
                left.remove(same)
            } else s.leaving = true
        }
        for (l in left) shown += Shown(l, 0f, false)
    }

    fun clear() {
        shown.clear()
    }

    /** The same line to the eye: its time within 1 dp, all of it within 1.4. */
    private fun alike(a: ArrivalLine, b: ArrivalLine): Boolean {
        val dp = World.dp(max(a.zoom, b.zoom))
        if (a.figure != b.figure || a.every != b.every || abs(a.zoom - b.zoom) > .5) return false
        if (hypot(a.timeX - b.timeX, a.timeY - b.timeY) * dp > 1) return false
        fun on(p: ArrivalLine, q: ArrivalLine) =
            (p.x.indices step 3).all { q.near(p.x[it], p.y[it]) * dp < 2.9 }
        return on(a, b) && on(b, a)
    }

    /**
     * [wallMillis] drives the fading of lines that a new scan or a new view has moved; everything
     * else follows from [minute], the shown time, alone. [still]: no fading (reduced motion).
     */
    fun frame(
        camera: Camera,
        minute: Long,
        around: Surroundings,
        inks: RainInks,
        wallMillis: Long,
        still: Boolean = false,
        calm: Float = 1f,
        reading: Reading? = null,
    ): WordsFrame {
        val dt = if (wall == 0L) 0f else (wallMillis - wall).coerceIn(0, 64) / 1000f
        wall = wallMillis
        // First the old goes, then the new comes: two states of one line are never seen together.
        for (s in shown) if (s.leaving) s.presence = if (still) 0f else s.presence - dt / .16f
        shown.removeAll { it.leaving && it.presence <= 0f }
        val clearing = shown.any { it.leaving }
        for (s in shown) if (!s.leaving && (still || !clearing))
            s.presence = if (still) 1f else min(1f, s.presence + dt / .28f)

        val glass = Box(0f, 0f, camera.width, camera.height)
        val names = around.names.map { it.on(camera) }
        val told = reading?.let { beside(it, camera, glass, names, around.furniture, minute) }
        val point = told?.let { Dot(camera.screenX(reading.x, reading.y), camera.screenY(reading.x, reading.y), reading.color, calm) }
            // Among the words of the page it would be one more sign.
            ?.takeIf { p -> around.furniture.none { it.holds(p.x, p.y, 5f) } }
        val mine = listOfNotNull(told, point?.let { Box.around(it.x, it.y, 5f, 5f, 5f) })
        val taken = ArrayList<Box>()
        val drawn = ArrayList<Triple<ArrivalLine, Box, Float>>()
        for (s in shown.sortedBy { it.line.at }) {
            val l = s.line
            val x = camera.screenX(l.timeX, l.timeY)
            val y = camera.screenY(l.timeX, l.timeY)
            val box = l.figure.box(x, y)
            var a = ease(s.presence) * life(l, minute) * apart(l, camera) * calm
            if (a <= 0f) continue
            a *= ease(box.inside(glass) / 8)
            for (f in around.furniture) a *= ease(f.gap(box) / 8)
            for (n in names) a *= ease(n.gap(box) / 4)
            // What was asked for stays; a time it would lie on goes.
            for (m in mine) a *= ease(m.gap(box) / 8)
            for (t in taken) a *= ease(t.gap(box) / 8)
            if (a < .004f) continue
            taken += box
            drawn += Triple(l, box, a)
        }
        val cuts = ArrayList<Cuts>()
        val letters = ArrayList<Letter>()
        val words = taken + mine
        for ((l, box, a) in drawn) {
            val x = camera.screenX(l.timeX, l.timeY)
            val y = camera.screenY(l.timeX, l.timeY)
            val color = inks.of(l.step, l.kind)
            cut(l, camera, color, a, box, words, names, around.furniture)?.let { cuts += it }
            l.figure.letters(x, y, color, a, letters)
        }
        if (told != null)
            reading.figure.letters(
                (told.left + told.right) / 2, told.top + reading.figure.up, reading.color, calm, letters,
            )
        val moving = shown.any { it.leaving || it.presence < 1f }
        return WordsFrame(cuts, letters, taken, moving, point, told)
    }

    /**
     * Where a reading stands: above its spot, below it or at its side, wherever it lies on the least. It keeps its side
     * while that is free. Null once the spot has left the glass.
     */
    private fun beside(
        r: Reading,
        c: Camera,
        glass: Box,
        names: List<Box>,
        furniture: List<Box>,
        minute: Long,
    ): Box? {
        val x = c.screenX(r.x, r.y)
        val y = c.screenY(r.x, r.y)
        val f = r.figure
        if (!glass.holds(x, y)) return null
        val times = shown.filter { !it.leaving && life(it.line, minute) > 0 }
            .map { it.line.figure.box(c.screenX(it.line.timeX, it.line.timeY), c.screenY(it.line.timeX, it.line.timeY)) }
        fun at(side: Int): Box {
            val b = when (side) {
                0 -> f.box(x, y - AWAY - f.down)
                1 -> f.box(x, y + AWAY + f.up)
                2 -> f.box(x + AWAY + f.halfWidth, y)
                else -> f.box(x - AWAY - f.halfWidth, y)
            }
            // Up and down it may slide along its spot, to stay on the glass.
            if (side > 1) return b
            return b.shifted((8 - b.left).coerceAtLeast(0f) - (b.right - glass.right + 8).coerceAtLeast(0f), 0f)
        }
        fun cost(b: Box) =
            (if (b.inside(glass) < 0) 1000 else 0) + (if (furniture.any { it.gap(b) < 0 }) 200 else if (furniture.any { it.gap(b) < 8 }) 100 else 0) +
                (if (times.any { it.gap(b) < 8 }) 10 else 0) +
                if (names.any { it.gap(b) < 0 }) 1 else 0
        val spot = r.x to r.y
        val costs = IntArray(4) { cost(at(it)) }
        if (sideOf != spot || costs[side] >= 10 && costs.min() < costs[side]) side = costs.indices.minBy { costs[it] }
        sideOf = spot
        return at(side)
    }

    /** Up over the first half pace of its life, away shortly before the front is there. */
    private fun life(l: ArrivalLine, minute: Long): Float {
        val pace = l.every * 60_000f
        val left = l.at - minute
        return ease((left - .05f * pace) / (.16f * pace)) *
            ease((LIFE - left / pace) / .4f)
    }

    /** Zoomed out under the finger, lines crowd before they are drawn anew: then they fade. */
    private fun apart(l: ArrivalLine, c: Camera): Float =
        ease((2.0.pow(c.zoom - l.zoom).toFloat() - .955f) / .045f)

    private fun cut(
        l: ArrivalLine,
        c: Camera,
        color: Int,
        alpha: Float,
        time: Box,
        times: List<Box>,
        names: List<Box>,
        furniture: List<Box>,
    ): Cuts? {
        val n = l.x.size
        val px = FloatArray(n) { c.screenX(l.x[it], l.y[it]) }
        val py = FloatArray(n) { c.screenY(l.x[it], l.y[it]) }
        val pace = hypot(px[1] - px[0], py[1] - py[0]).coerceAtLeast(.1f)
        val length = (n - 1) * pace
        val count = (length / PITCH).roundToInt().coerceIn(1, 400)
        val pitch = length / count
        val close = names.filter { b -> px.indices.any { b.holds(px[it], py[it], 12f) } }
        val out = FloatArray(count * Cuts.CORNERS * 2)
        var made = 0
        val x = FloatArray(Cuts.STEPS + 1)
        val y = FloatArray(Cuts.STEPS + 1)
        for (i in 0 until count) {
            val s0 = (i + .09f) * pitch
            val s1 = (i + .91f) * pitch
            // The line itself runs out at both ends.
            val e = min(1f, .30f + min(s0, length - s1) / 70f)
            var free = true
            for (j in 0..Cuts.STEPS) {
                val at = ((s0 + (s1 - s0) * j / Cuts.STEPS) / pace).coerceIn(0f, n - 1.001f)
                val k = floor(at).toInt()
                x[j] = px[k] + (px[k + 1] - px[k]) * (at - k)
                y[j] = py[k] + (py[k + 1] - py[k]) * (at - k)
                val u = x[j]
                val v = y[j]
                if (
                    time.holds(u, v, 3f) ||
                        times.any { it.holds(u, v, 4f) } ||
                        close.any { it.holds(u, v, 2f) } ||
                        furniture.any { it.holds(u, v, 2f) }
                ) {
                    free = false
                    break
                }
            }
            if (!free || x.all { it < -20 || it > c.width + 20 }) continue
            val o = made * Cuts.CORNERS * 2
            for (j in 0..Cuts.STEPS) {
                val a = max(0, j - 1)
                val b = min(Cuts.STEPS, j + 1)
                val dx = x[b] - x[a]
                val dy = y[b] - y[a]
                val d = hypot(dx, dy).coerceAtLeast(1e-3f)
                val t = min(1f, .06f + .94f * j / Cuts.STEPS)
                val w = (.34f + .72f * sin(PI * t).toFloat().coerceAtLeast(0f).pow(.75f)) * e
                out[o + 2 * j] = x[j] - dy / d * w
                out[o + 2 * j + 1] = y[j] + dx / d * w
                val r = o + 2 * (Cuts.CORNERS - 1 - j)
                out[r] = x[j] + dy / d * w
                out[r + 1] = y[j] - dx / d * w
            }
            made++
        }
        if (made == 0) return null
        return Cuts(color, alpha, out.copyOf(made * Cuts.CORNERS * 2), made)
    }

    private companion object {
        const val PITCH = 13f
        /** dp from the spot to the words that belong to it. */
        const val AWAY = 9f
        const val LIFE = LinesPlanner.LIVES + .5f
    }
}
