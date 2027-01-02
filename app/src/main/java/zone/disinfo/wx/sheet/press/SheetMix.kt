package zone.disinfo.wx.sheet.press

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import zone.disinfo.wx.city.press.Grey
import zone.disinfo.wx.sheet.SheetPlace

/** Chance out of whole numbers, the same on every chip and here: FORMAT.md 11. Names as in press.js. */
internal object Chance {
    private fun mz(n: Int): Int {
        var x = n
        x = x xor (x ushr 15)
        x *= 0x2C1B3C6D
        x = x xor (x ushr 12)
        x *= 0x297A2D39
        return x xor (x ushr 15)
    }

    fun hc(a: Int, b: Int, s: Int): Double = (mz(a * 0x9E3779B1.toInt() + b * 0x85EBCA77.toInt() + s * 0xC2B2AE3D.toInt()) ushr 8) / 16777216.0

    /** Smooth noise between whole places, as fn in FR and n2 in RVS. */
    fun soft(x: Double, y: Double, s: Int): Double {
        val i = floor(x).toInt()
        val j = floor(y).toInt()
        val u = (x - i).let { it * it * (3 - 2 * it) }
        val w = (y - j).let { it * it * (3 - 2 * it) }
        val a = hc(i, j, s)
        val c = hc(i, j + 1, s)
        return (a + (hc(i + 1, j, s) - a) * u) * (1 - w) + (c + (hc(i + 1, j + 1, s) - c) * u) * w
    }
}

/** From 0 to 1 while x goes from a to b, softly at both ends; b may lie under a. */
internal fun ss(a: Double, b: Double, x: Double): Double = ((x - a) / (b - a)).coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

internal fun sm(x: Double): Double = ss(0.0, 1.0, x)

/** What the framing of a glass says: how many page units one unit of the land is, and whether the glass is a tall one. */
internal val SheetPlace.z: Double get() = 412.0 / width
/** By what is seen over the strip of hours: the window itself goes on under it. */
internal val SheetPlace.isTall: Boolean get() = (foot - top) * z >= 722

/**
 * Which lights an hour has and how much of each, who is there, where a storm's edge stands: `mix`, `wants` and `edgeAt` of press.js, number for number. No byte and no chip; the picture without a chip, the inks of the
 * letters and the living press all ask here. [leaves] reads a map of steps at half a dot to a unit.
 */
internal class SheetMix(val land: SheetLand, /** As it was asked for. */ val told: SheetHour, val place: SheetPlace, private val leaves: ((Int) -> Grey)? = null, /** That of the file, whether it is worn or not. */ val given: Robe? = null) {
    /** [night]: how far it goes through the night, 0 for a light that has one of its own. */
    class Weight(val light: Light, val share: Double, val night: Double)

    /** A light that comes over the page instead of being mixed. [way]: how far it has come. */
    class Front(val light: Light, val way: Double, val night: Double, val goes: Boolean)

    /** The dress, in an hour that is kept. */
    val robe: Robe? = given.takeIf { told.dress }

    private val kinds = land.lights(told.month)

    /** [told]; but fog for which the land has neither a light nor banks that come with it, as California has under its clear sky, closes the sky: all of it from where the words say fog. */
    val hour: SheetHour = if (told.fog > 0 && Kind.Fog !in kinds && !land.hasBanks) told.copy(cloud = max(told.cloud, min(1.0, 2 * told.fog))) else told

    /** At most four, together 1, the strongest first. */
    val weights: List<Weight>
    val front: Front?

    /** Where the edge stands at y 380, from which side, 0 none, 1 coming, 2 going, and how it leans: `fr`. */
    val fr: FloatArray
    /** The light of the land that is mixed, whatever comes over it. */
    val under: Lit
    /** The light in which something falls, everywhere on the page: that of a front comes with it. */
    val falling: Lit
    /** How far the evening has taken over from the morning, 0 to 1. */
    private val pm: Double
    private val byKind: Map<Kind, Double>
    /** The kind that the hour counts as. */
    val main: Kind
    /** 0: what stands nearest is still, 1: the first gust, 2: the storm. It never fades. */
    val stage: Int
    /** The land printed without what stands nearest, for where it has turned; and how much of it lies over the lights already. */
    val open: Int?
    val og: Double

    /** Two lands with a different tree each: that of the strongest light and that of the front, both without it. Then [open] is the first of them. */
    val pair: Pair<Int, Int>?

    val isTall = place.isTall

    /** The map of steps: other trees, another map. */
    val steps: Int? = land.steps(isTall, hour.month)

    /** 1 without cloud, snow, fog and dust: so clear are the shadows. */
    val clear: Double
    /** So clear are sun, moon and stars: by what falls, not by what lies, for a clear night over snow has its stars. */
    val sky: Double

    init {
        val s = hour
        val sun = max(-90.0, s.sun)
        // The side of noon: a light of the morning gives way to that of the evening within an hour and a half round noon, and round midnight.
        val n = s.noon
        pm = if (n == null) (if (s.isMorning) 0.0 else 1.0) else if (abs(n) < 6) ss(-.75, .75, n) else if (n > 0) 1 - .5 * ss(11.25, 12.0, n) else .5 * ss(-11.25, -12.0, n)

        fun beside(all: List<Light>): List<Weight>? {
            val l = all.sortedBy { it.sun }
            if (l.isEmpty()) return null
            val i = l.indexOfFirst { it.sun > sun }.let { if (it < 0) l.size else it }
            val a = l[max(0, i - 1)]
            val b = l[min(l.size - 1, i)]
            val k = if (a === b) 0.0 else (sun - a.sun) / (b.sun - a.sun)
            val night = if (l[0].sun > -3) 1 - sm((sun + 9) / 11) else 0.0
            return listOf(Weight(a, 1 - k, night), Weight(b, k, night)).filter { it.share > 0 }
        }

        fun row(kind: Kind): List<Weight>? {
            val all = kinds[kind].orEmpty()
            if (all.all { it.isMorning == null }) return beside(all)
            val early = if (pm < 1) beside(all.filter { it.isMorning != false }) else null
            val late = if (pm > 0) beside(all.filter { it.isMorning != true }) else null
            if (early == null || late == null) return early ?: late
            return early.map { Weight(it.light, it.share * (1 - pm), it.night) } + late.map { Weight(it.light, it.share * pm, it.night) }
        }

        var w = row(Kind.Clear) ?: row(Kind.Grey) ?: listOf(Weight(land.lights[0], 1.0, 0.0))
        fun over(d: List<Weight>?, share: Double) {
            val k = sm(share)
            if (d == null || k <= 0) return
            w = w.map { Weight(it.light, it.share * (1 - k), it.night) } + d.map { Weight(it.light, it.share * k, it.night) }
        }
        over(row(Kind.Grey), s.cloud)
        // One front at a time: the storm before the dust, the dust before the snow.
        var front: Front? = null
        for (kind in listOf(Kind.Snow, Kind.Dust)) {
            val d = row(kind)
            val a = if (kind == Kind.Snow) s.white else s.dust
            if (d != null && d[0].light.isFront) {
                if (a > .002 && a < .998 && s.storm <= .002 && !(kind == Kind.Snow && s.dust > .002 && Kind.Dust in kinds)) front = (if (d.size > 1 && d[1].share > d[0].share) d[1] else d[0]).let { Front(it.light, a, it.night, if (kind == Kind.Snow) s.whiteGoes else s.dustGoes) }
                else over(d, if (a > .5) 1.0 else 0.0)
            } else over(d, a)
        }
        val storm = row(Kind.Storm)
        if (storm == null) {
            if (s.storm > 0) over(row(Kind.Grey), s.storm)
        } else if (storm[0].light.isFront) {
            if (s.storm > .002) front = Front(storm[0].light, min(1.0, s.storm), storm[0].night, s.stormGoes && s.storm < 1)
        } else over(storm, s.storm)
        over(row(Kind.Fog), s.fog)
        val once = LinkedHashMap<Light, Weight>()
        for (e in w) once[e.light] = once[e.light]?.let { Weight(it.light, it.share + e.share, it.night) } ?: e
        // Less than half a step of a colour is not seen, but would cost a plate on the chip.
        val strongest = once.values.sortedByDescending { it.share }
        val new = front?.light?.takeIf { it.kind != Kind.Storm }?.open(isTall)
        pair = strongest[0].light.open(isTall)?.let { old -> new?.let { old to it } }
        val most = strongest.take(if (pair != null) 3 else 4).let { l -> l.filterIndexed { i, e -> i == 0 || e.share > .002 } }
        val all = most.sumOf { it.share }
        weights = most.map { Weight(it.light, it.share / all, it.night) }
        this.front = front

        val dir = land.dir
        val vw = place.width.toDouble()
        val vx = place.left.toDouble()
        val go = if (front == null) 0.0 else if (front.goes) 1 - front.way else front.way
        fr = floatArrayOf((if (front == null) 0.0 else if (dir > 0) vx - 240 + (vw + 630) * go else vx + vw + 240 - (vw + 630) * go).toFloat(), dir.toFloat(), if (front == null) 0f else if (front.goes) 2f else 1f, (.47 * dir).toFloat())
        val tint = FloatArray(3) { i -> weights.sumOf { it.share * it.light.tint[i] }.toFloat() }
        val nightAll = weights.sumOf { it.share * if (it.night > 0) it.night else if (it.light.sun <= -3 && it.light.kind == Kind.Clear) min(1.0, sm(-it.light.sun / 10)) else 0.0 }
        under = Lit(tint, nightAll, FloatArray(4) { i -> weights.sumOf { it.share * nk(it.light)[i] }.toFloat() })
        falling = lit(front?.way ?: 0.0)
        val byKind = LinkedHashMap<Kind, Double>()
        for (e in weights) byKind[e.light.kind] = (byKind[e.light.kind] ?: 0.0) + e.share
        this.byKind = byKind
        // What stands nearest turns in three stages, when the thickest rain of the edge goes over it. Without the land behind it there are two, and they wait until the edge has passed all of it.
        val isStorm = front?.light?.kind == Kind.Storm
        val three = front != null && pair == null && (land.hasStages || land.opens && (isStorm || land.back != null))
        stage = when {
            front == null -> 0
            three && front.goes -> if (go < .30) 2 else if (go < (land.back ?: .42)) 1 else 0
            three -> if (go < .26) 0 else if (go < (land.back?.takeIf { !isStorm } ?: .44)) 1 else 2
            pair != null -> if (if (front.goes) go < .45 else go > .45) 2 else 0
            front.goes -> if (go < .24) 2 else 0
            else -> if (go > .55) 2 else 0
        }
        main = if (stage == 2) front!!.light.kind else byKind.maxByOrNull { it.value }!!.key
        // Coming, the light before the storm draws up ahead of the edge; going, the grey land stands behind the tree.
        open = if (pair != null) pair.first else if (front == null || !isStorm && land.back == null) null else if (front.goes) land.open(isTall) else land.gustLand(isTall) ?: land.open(isTall)
        og = if (pair == null && open != null && !front!!.goes && land.gustOpens) sm(front.way / .24) else 0.0
        clear = (1 - s.cloud) * (1 - (byKind[Kind.Snow] ?: 0.0)) * (1 - (byKind[Kind.Fog] ?: 0.0)) * (1 - (byKind[Kind.Dust] ?: 0.0))
        sky = (1 - s.cloud) * (1 - min(1.0, s.snow * 4)) * (1 - (byKind[Kind.Fog] ?: 0.0)) * (1 - (byKind[Kind.Dust] ?: 0.0))
    }

    /** The storm's own light prints with its cuts. */
    val cuts: Light? get() = front?.light?.takeIf { it === land.cutLight }

    /** The glow of the strongest light that has one of its own. */
    val glow: Int? get() = weights.firstOrNull { it.light.glow != null }?.light?.glow ?: land.glow

    /** Every plate that this picture is mixed of. */
    fun plates(): List<Int> = (weights.map { it.light.plate } + listOfNotNull(front?.light?.plate, open, pair?.second)).distinct()

    /** Rain falls where the storm stands, and else only while the words say so. The amount before the edge, and behind it. */
    val rain: Pair<Double, Double>?
        get() {
            val r = if (hour.rain < RAIN) 0.0 else hour.rain
            return if (front?.light?.kind == Kind.Storm) min(.25, r) to 1.18 else if (r > 0) r to r else null
        }

    /* ------------------------------------------------------------ who is there */

    /** Everybody who is there at this hour, by [Somebody.who], never two of the same: first those that ask nobody, then those that do not come while another is there, then those that go with another.
     * A dress comes first, by the same three turns among its own, and takes the place of their [Somebody.who]; then those of the land whom it leaves there. */
    fun wants(): Map<String, Somebody> {
        val out = LinkedHashMap<String, Somebody>()
        fun isThere(ids: List<String>) = out.values.any { it.id in ids }
        fun take(all: List<Somebody>) { for (pass in 0..2) for (c in all) {
            if (c.who in out || c.frame != null && c.frame != (if (isTall) Frame.Tall else Frame.Short)) continue
            if (c.whens.any { q -> (if (q.of != null) 2 else if (q.unless != null) 1 else 0) == pass && holds(q) && (q.of == null || isThere(q.of)) && (q.unless == null || !isThere(q.unless)) }) out[c.who] = c
        } }
        robe?.let { take(it.company) }
        take(robe?.let { r -> land.company.filter { r.leaves(it, hour.clock) } } ?: land.company)
        return out
    }

    private fun holds(q: When): Boolean {
        val s = hour
        fun Span?.takes(x: Double?) = this == null || x != null && x in this
        return q.amounts.all { (a, span) -> a.of(s) in span } && q.hours.takes(s.clock) && (q.kinds == null || main.word in q.kinds) && (q.months == null || s.month in q.months) && q.degrees.takes(s.degrees) &&
            q.wind.takes(s.wind) && q.sun.takes(s.sun) && (q.isMorning == null || q.isMorning == s.isMorning) && q.tide.takes(s.tide) && q.after.takes(s.after) && q.since.takes(s.since) &&
            (if (q.stage == null) stage != 1 || q.inAnyStage else q.stage == stage && !(q.isComing && front?.goes == true)) && s.rain in q.rain
    }

    /** In which light something stands or falls: the colour of it, how much night lies on it, and which. */
    class Lit(val tint: FloatArray, val night: Double, val nk: FloatArray)

    private fun lit(share: Double): Lit {
        val f = front
        if (f == null || share <= 0) return under
        fun mix(a: Float, b: Float) = (a + (b - a) * share).toFloat()
        val nk = nk(f.light)
        return Lit(FloatArray(3) { mix(under.tint[it], f.light.tint[it]) }, under.night + (f.night - under.night) * share, FloatArray(4) { mix(under.nk[it], nk[it]) })
    }

    /**
     * The light in which [c] stands. While a front goes over the page it is that of the ground on which it stands: so nobody is black on snow that still lies there. It turns as the edge goes by, softly, and at the front itself
     * with it; so it is the same as without a front before that comes and after it has gone.
     */
    fun lit(c: Somebody, sheet: Laid? = c.sheet): Lit {
        val f = front ?: return under
        if (c.step > 2) return lit(if (stage == 2) 1.0 else 0.0)
        val at = sheet?.at ?: return under
        val y = at[1] + at[3]
        val e = (fr[0] + fr[3] * (y - 380) - (at[0] + at[2] / 2)) * fr[1] - 70 * c.step
        val soft = (at[2] / 2.0).coerceIn(48.0, 120.0)
        return lit(ss(-soft, soft, e.toDouble()).let { if (f.goes) 1 - it else it })
    }

    /** The shadows that may lie there, those of a dress while it is worn. */
    val casts: List<Shadow> get() = robe?.let { land.shadows + it.shadows } ?: land.shadows

    /** What the land is shaded by while [here] says who is there, and how strongly. Where morning and evening cast the same shadow it is one: laid twice it would grow pale at noon. */
    fun shadows(here: (String) -> Boolean): List<Pair<Shadow, Double>> {
        val out = ArrayList<Pair<Shadow, Double>>()
        for (c in casts) {
            val k = strength(c, here)
            if (k <= 0) continue
            val i = if (c.isMorning == null || c.isMoon) -1 else out.indexOfFirst { (o, _) -> o.isMorning == !c.isMorning && !o.isMoon && o.sheet.part == c.sheet.part && o.sheet.at.contentEquals(c.sheet.at) && o.ink.contentEquals(c.ink) }
            if (i < 0) out += c to k else out[i] = out[i].let { (o, more) -> o to min(1.0, more + k) }
        }
        return out.filter { it.second >= FAINT }
    }

    /** One of the morning gives way to those of the evening as the lights do. */
    private fun strength(c: Shadow, here: (String) -> Boolean): Double {
        val s = hour
        val half = if (c.isMorning == null || c.isMoon) 1.0 else if (c.isMorning) 1 - pm else pm
        if (half <= 0 || c.of != null && !here(c.of) || c.months != null && s.month !in c.months) return 0.0
        if (c.isMoon) return clear * (s.moon?.lit?.toDouble() ?: 0.0) * sm((-4 - s.sun) / 8)
        val q = max(1e-6, (c.sunTo - c.sunFrom) / 4)
        return half * clear * minOf((s.sun - c.sunFrom) / q, if (c.sunTo >= 90) 1.0 else (c.sunTo - s.sun) / q, 1.0).coerceAtLeast(0.0)
    }

    /** Where a shadow of the moon begins to lean, and how much. */
    fun shear(c: Shadow): FloatArray? {
        val t = c.turn ?: return null
        val way = hour.moon?.way ?: return null
        return floatArrayOf(t[0], t[1] + (t[2] - t[1]) * way)
    }

    /** Sun, moon, and their light on the water: where, and how strong. Null: under, or hidden. */
    class Shine(val x: Double, val y: Double, val strength: Double, val onWater: Double)

    val stars: Double get() {
        val m = hour.moon
        val moonDim = if (m != null) 1.0 - 0.45 * m.lit.toDouble() else 1.0
        return sky * sm((-4 - hour.sun) / 8) * moonDim * (1.0 - hour.smoke * 0.85)
    }

    val sun: Shine?
        get() {
            val body = land.heaven.sun ?: return null
            val (x, y) = body.at(hour.day ?: return null)
            // High up the light tells it, not a disc.
            return Shine(x, y, sky * sm((9 - hour.sun) / 2), sky * water(land.heaven.sunPath, x))
        }

    val moon: Shine?
        get() {
            val body = land.heaven.moon ?: return null
            val m = hour.moon ?: return null
            val (x, y) = body.at(m.way.toDouble())
            // Never behind letters: it is gone before it touches them.
            val far = boxes().minOf { b -> hypot(max(b[0] - x, x - b[2]).coerceAtLeast(0.0), 1.9 * max(b[1] - y, y - b[3]).coerceAtLeast(0.0)) }.coerceAtMost(1000.0)
            // There or not there, never grey.
            val k = if (far > body.radius * 5.8 && sky > .45 && !isLeafy(x, y, body.radius.toDouble())) sm((2 - hour.sun) / 8) else 0.0
            return Shine(x, y, k, k * water(land.heaven.path, x))
        }

    /** Does a tree stand before this disc? Then there is no moon until it stands clear: a scrap of it between leaves reads as paper. */
    private fun isLeafy(x: Double, y: Double, r: Double): Boolean {
        val map = leaves?.invoke(steps ?: return false) ?: return false
        var covered = 0
        var all = 0
        var v = -r
        while (v <= r) {
            var u = -r
            while (u <= r) {
                if (u * u + v * v <= r * r) {
                    val i = (x + u).toInt() shr 1
                    val j = (y + v).toInt() shr 1
                    all++
                    if (i in 0 until map.width && j in 0 until map.height && map.bytes[j * map.width + i].toInt() and 255 > 200) covered++
                }
                u += 2
            }
            v += 2
        }
        return covered > all * .06
    }

    private fun water(path: LightPath?, x: Double) = if (path == null) 0.0 else max(0.0, 1 - abs(x - path.x) / 70)

    /** Always four boxes round which what falls grows thin; one that nobody needs lies far outside. The second is the number. */
    fun boxes(): List<FloatArray> = List(4) { i -> place.words.getOrNull(i)?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) } ?: OUTSIDE }

    /* ------------------------------------------------------------ the edge */

    /** `off_` of FR: how far a place lies behind the edge. */
    fun off(x: Double, y: Double): Double = (fr[0] + fr[3] * (y - 380) - x) * fr[1] + 52 * (Chance.soft(x * .013, y * .030, 51) - .5) + 16 * (Chance.soft(x * .05, y * .11, 51) - .5)

    /** `side` of FR: how much of a place of this depth belongs to the light that comes over the page. */
    fun side(x: Double, y: Double, step: Double): Double {
        if (fr[2] < .5f) return 0.0
        if (step > 2.5) return if (stage >= 2) 1.0 else 0.0
        val s = if (step > .5) ss(-1.0, 1.0, off(x, y) - 70 * step + 130 * (Chance.soft(x * .0065 + 7, y * .052 + 7, 51) - .5) + 26 * (Chance.soft(x * .030 + 3, y * .19 + 3, 51) - .5)) else ss(-7.0, 7.0, off(x, y))
        return if (fr[2] > 1.5f) 1 - s else s
    }

    /** The cloud lies to the left of the edge. */
    val isLeft: Boolean get() = land.fromLeft != (front?.goes ?: false)

    /** The x between [from] and [to] at which the cloud ends in the row [y], a little inside it: on its soft rim the dark ink stands off better. `edgeAt`, but in units of the land. */
    fun edgeAt(y: Double, from: Double, to: Double): Double {
        val step = 1 / place.z
        val goes = front?.goes ?: false
        fun isIn(x: Double) = off(x, y).let { if (goes) it < -2 else it > 2 }
        var x = if (isLeft) from else to
        if (isLeft) while (x <= to && isIn(x)) x += step else while (x >= from && isIn(x)) x -= step
        return x.coerceIn(from, to)
    }

    /** The sky over lying snow is as open as that before it, so a front of snow hides no stars. */
    val hidesHeaven: Boolean get() = front?.light?.kind != Kind.Snow

    companion object {
        /** What is weaker is not printed. */
        const val FAINT = .004
        /** Above the drawing its sky goes on, turned over and back again in so many units: far down it is paler, and that would come back at the top. */
        const val FOLD = 64f

        /** The height of the drawing that stands at the height [y] of the window. */
        fun fold(y: Float): Float = if (y >= 0) y else FOLD - abs(FOLD - (-y) % (2 * FOLD))

        /** Less rain is neither printed nor said. */
        const val RAIN = .12
        private val OUTSIDE = floatArrayOf(-999f, -999f, -998f, -998f)

        /** The ink of a light's night and how it is raised, as the shaders want it. */
        fun nk(l: Light): FloatArray = floatArrayOf(l.night.ink[0], l.night.ink[1], l.night.ink[2], l.night.k)
    }
}
