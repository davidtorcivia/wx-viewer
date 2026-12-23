package zone.disinfo.wx.print

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/** What the press must know about one of the two cuttings besides its pictures. */
internal class LiveWood(file: RiverFile, val storm: Boolean) {
    val name = if (storm) "storm" else "calm"
    private val seed = file.number("$name.seed").toInt()
    /** [PLANK_COLUMNS] x [PLANK_ROWS] texels of what kind of wood each block is, and the wood of each wide wipe. */
    val planks = file.row("$name.planks")
    /** For every region: which two planks its wipes are pulled from, and how the streaks run. */
    val wipePlanks = file.row("$name.rg")
    val wipeHairs = file.row("$name.rh")
    val wipeStreaks = file.row("$name.rs")
    val streakiness = file.row("$name.nk")
    val tint = file.row("$name.tint")
    private val strip = file.row("$name.strip")
    /** The rows that have a second cut: the hills of the storm, the pines of the calm day. */
    val stripTop = strip[0].toInt()
    val stripHeight = strip[1].toInt()
    val figures = file.words("$name.figures")
    /** Six numbers each: width, height, place on the sheet of figures, and where the feet are, all px. */
    private val figure = file.row("$name.figure")
    private val ids = file.row("$name.ids")
    private val slow = file.row("$name.lattice")

    /** Which ink the shader must know by its number; 0 where this cutting has none. */
    val windowLamp get() = ids[0]
    val doorLamp get() = ids[1]
    val stormLamp get() = ids[2]
    val lantern get() = ids[3]
    val current get() = ids[4]
    val hillsKey get() = ids[5]
    val foldKey get() = ids[6]
    val hillsCrest get() = ids[7]

    fun width(pose: Int) = figure[pose * 6].toInt()
    fun height(pose: Int) = figure[pose * 6 + 1].toInt()
    fun sheetX(pose: Int) = figure[pose * 6 + 2].toInt()
    fun sheetY(pose: Int) = figure[pose * 6 + 3].toInt()
    fun footX(pose: Int) = figure[pose * 6 + 4]
    fun footY(pose: Int) = figure[pose * 6 + 5]

    val latticeLayers = slow.size / 2 + 2

    /** Slow unevenness every 8 dp: layer 0 for the small blocks, 1 for the sheet, then one for each plank of a wipe. */
    fun lattice(): FloatArray {
        val s = seed.toDouble()
        val one = LATTICE_WIDTH * LATTICE_HEIGHT * 4
        val out = FloatArray(one * latticeLayers)
        fun Field.sheet(channel: Int) {
            add(channel, .10, .09, s * 3, .075, .0)
            add(channel, .045, .30, .0, .26, s)
        }
        fun layer(at: Int, fill: Field.() -> Unit) = Field(LATTICE_WIDTH, LATTICE_HEIGHT, 4).apply(fill).data.copyInto(out, at * one)
        layer(0) {
            add(0, 1.5, .13, 5.0, .17, .0)
            add(0, .9, .34, .0, .40, 5.0)
            add(0, .5, .03, 5.0, .42, .0)
            add(1, 3.2, .14, .0, .2, 5.0)
            sheet(2)
        }
        val random = PrintRandom(seed * 61 + 3)
        hairs(random) { _, _, _ -> }
        val way = random.next() * 6.28
        val across = cos(way) * .016
        val down = sin(way) * .016
        layer(1) {
            add(0, .095, .055, s, .05, .0)
            add(0, .040, .15, .0, .13, s)
            add(0, .012, .5, s, .45, .0)
            add(1, .060, .045, .0, .04, s * 5)
            add(1, .016, .2, s, .17, .0)
            add(2, .080, .055, s, .05, .0)
            add(2, .040, .15, .0, .13, s)
            add(2, .012, .5, s, .45, .0)
            for (y in 0 until h) for (x in 0 until w) {
                val i = (y * w + x) * 4
                data[i] = (data[i] + across * (x / 26.0 - 1) + down * (y / 56.0 - 1)).toFloat()
                val t = ((y * 8 + 10) / 80.0).coerceIn(0.0, 1.0)
                data[i + 2] = if (storm) 0f else (((.014 + data[i + 2]) / .21).coerceIn(0.0, 1.0) * t * t * (3 - 2 * t)).toFloat()
            }
        }
        for (plank in 0 until slow.size / 2) layer(plank + 2) {
            val m = slow[plank * 2].toDouble()
            val own = slow[plank * 2 + 1].toDouble()
            add(0, m * 1.5, .13, own, .17, .0)
            add(0, m * .9, .34, .0, .40, own)
            add(0, m * .5, .03, own, .42, .0)
            sheet(0)
            add(1, 3.2, .14, .0, .2, own)
            add(3, 7.0, .16, own, .22, .0)
            add(3, 2.6, .5, .0, .5, own)
        }
        return out
    }

    /** The hairs in the sheet, [HAIR_SCALE] px per dp. */
    fun hairs(): List<Cut> = buildList {
        hairs(PrintRandom(seed * 61 + 3)) { points, width, alpha -> add(Cut(Shape(listOf(Shape.Line(points, false))), width, false, alpha)) }
    }

    private inline fun hairs(r: PrintRandom, put: (FloatArray, Float, Float) -> Unit) = repeat(30) { i ->
        var x = r.next() * 412
        var y = r.next() * 892
        var a = r.next() * 7
        val long = i < 7
        val l = if (long) 12 + r.next() * 22 else 2 + r.next() * r.next() * 11
        val alpha = if (long) .35 + .3 * r.next() else .2 + .45 * r.next()
        val width = if (long) .18 + .12 * r.next() else .14 + .16 * r.next()
        val bend = (r.next() - .5) * 1.4
        val p = FloatArray(18)
        p[0] = x.toFloat()
        p[1] = y.toFloat()
        for (k in 1..8) {
            x += cos(a) * l / 8
            y += sin(a) * l / 8
            a += bend / 3 + (r.next() - .5) * .3
            p[k * 2] = x.toFloat()
            p[k * 2 + 1] = y.toFloat()
        }
        put(p, width.toFloat(), alpha.toFloat())
    }

    companion object {
        /** Px of every full picture of a cutting. */
        const val WIDTH = 824
        const val HEIGHT = 1784
        const val PLANK_COLUMNS = 24
        const val PLANK_ROWS = 200
        const val LATTICE_WIDTH = 55
        const val LATTICE_HEIGHT = 115
        /** Px per dp at which the hairs of the sheet are drawn. */
        const val HAIR_SCALE = 3
    }
}

/** Who stands where, in whole px of the sheet, so that a figure is never smeared. Filled again for every frame. */
internal class People(private val script: LightScript) {
    /** For each: its pose, the left and top of it, mirrored + 2 x behind the farm. */
    val stand = IntArray(Light.MAX_FIGURES * 4)
    var count = 0
        private set

    /** [step] as in [Forme.fill]. */
    fun fill(light: Light, wood: LiveWood, step: Int) {
        count = light.whoCount
        for (i in 0 until count) {
            val rest = light.who[i]
            val gesture = light.whoGesture[i]
            val pose = if (gesture < 0) rest else script.gestures[gesture].pose(rest, step)
            val way = light.whoWay[i]
            val foot = if (way and 1 == 1) wood.width(pose) - wood.footX(pose) else wood.footX(pose)
            stand[i * 4] = pose
            stand[i * 4 + 1] = (light.whoX[i] * 2 - foot).roundToInt()
            stand[i * 4 + 2] = (light.whoY[i] * 2 - wood.footY(pose)).roundToInt()
            stand[i * 4 + 3] = way
        }
    }
}

/**
 * The forme: all that one frame tells the chip, worked out from a [Light]. The inks lie in [palette], a picture of
 * [WIDTH] x [HEIGHT] texels of density and strength, by the number a block has in the wood; the rest are the uniforms of
 * [LiveShaders.FRAME]. Filled again for every frame, without garbage.
 */
internal class Forme(private val script: LightScript) {
    val palette = FloatArray(WIDTH * HEIGHT * 4)
    val paper = FloatArray(3)
    val sun = FloatArray(4)
    val moon = FloatArray(4)
    val sky = FloatArray(4)
    val glint = FloatArray(4)
    val wind = FloatArray(4)
    val smoke = FloatArray(4)
    val misc = FloatArray(4)
    val misc2 = FloatArray(4)
    val mist = FloatArray(12)
    var bars = 0
    val bar = FloatArray(32)
    val bar2 = FloatArray(32)
    var clouds = 0
    val cloudAt = FloatArray(12)
    val cloudCut = FloatArray(12)
    val hill = FloatArray(4)
    val foot = FloatArray(4)
    val near = FloatArray(4)
    /** Whether the second cut of the strip is on the press: [LiveWood.stripTop]. */
    var second = false

    private val v = Column()

    /** Where the script keeps each number. */
    private inner class Column {
        private fun c(name: String) = script.column(name)
        val paper = c("paper"); val deep = c("deep"); val stars = c("stars"); val hills = c("hills"); val foot = c("foot"); val wind = c("wind")
        val sun = c("sun.a"); val sunInk = c("sun.ink"); val sunPath = c("sun.path.a"); val sunPathInk = c("sun.path.ink")
        val moon = c("moon.a"); val moonInk = c("moon.ink"); val moonPath = c("moon.path.a"); val moonPathInk = c("moon.path.ink"); val phase = c("moon.phase")
        val lamp = c("lamp.a"); val lampWater = c("lamp.water"); val lampInk = c("lamp.ink"); val rainInk = c("rain.ink")
        val cloud = c("cloud.s"); val shift = c("cloud.shift"); val bars = c("cloud.bars"); val drift = c("cloud.x"); val amount = c("cloud.amount")
        val barInk = c("cloud.bar"); val lit = c("cloud.lit"); val black = c("cloud.ink"); val grey = c("cloud.grey")
        val far = c("mist.far"); val low = c("mist.low"); val river = c("mist.river"); val mistInk = c("mist.ink")
        val smokeKey = c("smoke.key"); val smokeVeil = c("smoke.veil")
        val inks = c("inks"); val pulls = c("pulls"); val clouds = c("clouds")
    }

    /** [step] counts the steps of the moving picture; below 0 it stands still. */
    fun fill(light: Light, wood: LiveWood, step: Int) {
        val n = light.v
        val storm = light.storm
        val deep = n[v.deep].coerceIn(0f, 1f)
        inks(light, wood)

        for (i in 0..2) paper[i] = n[v.paper + i]
        val on = ((n[v.lamp] - .35f) / .3f).coerceIn(0f, 1f)
        val lamp = on * on * (3 - 2 * on) * minOf(1f, n[v.lamp] * 1.15f)
        val sunA = n[v.sun]
        val moonA = n[v.moon]
        sun.set(light.sun[0], light.sun[1], if (sunA > .01f) light.sun[2] else 0f, sunA)
        moon.set(light.moon[0], light.moon[1], if (moonA > .01f) light.moon[2] else 0f, if (n[v.phase] > .97f) 1f else n[v.phase])
        sky.set(if (n[v.stars] > .02f) n[v.stars] else 0f, if (n[v.cloud] > .01f) n[v.cloud] else 0f, n[v.shift], n[v.amount])
        glint.set(n[v.sunPath], n[v.moonPath], 0f, moonA)

        val moves = step >= 0
        val blow = 1 - exp(-n[v.wind] / 24)
        val lean = if (storm) 0f else blow - 1 + exp(-4 / 24f)
        val gust = if (storm) 3.2f * (n[v.wind] / 38).coerceIn(0f, 1f) else 5 + 34 * blow
        wind.set(if (moves) gust else 0f, maxOf(step, 0).toFloat(), lean * 70, .45f + .55f * blow)
        val gale = if (n[v.wind] > (if (storm) 29 else 9)) 1 else 0
        smoke.set(light.smoke, if (storm) 1f else 0f, if (moves) (step shr 2 and 3).toFloat() else 0f, if (light.smoke > .02f) (if (storm) 2 + gale else gale).toFloat() else -1f)
        misc.set(if (moves) 1f else 0f, 1.07f + .42f * deep, if (light.rain > .01f) 1f else 0f, lamp)
        misc2.set(wood.current, deep, if (lamp > .05f) n[v.lampWater] else 0f, moonA * n[v.moonPath])
        mist.set(n[v.far], n[v.far + 1], n[v.far + 2], 0f)
        for (i in 0..2) mist[4 + i] = n[v.low + i]
        for (i in 0..1) mist[8 + i] = n[v.river + i]

        bars(n[v.bars], n[v.drift])
        clouds = light.cloudCount
        for (i in 0 until clouds) {
            val c = light.clouds[i]
            val at = v.clouds + c * LightScript.CLOUD
            val box = script.cloudBox
            cloudAt.set(n[at + 1], n[at + 2], box[c * 4], box[c * 4 + 1], i)
            cloudCut.set(n[at], box[c * 4 + 2], box[c * 4 + 3], n[at + 14], i)
        }

        // The hills of the fair day come in behind a slanted front, in two halves: first over the old strip, then the new.
        val hills = if (storm) n[v.hills].coerceIn(0f, 1f) else 1f
        val first = hills < .5f
        hill.set(
            if (hills <= 0 || hills >= 1) 0f else if (first) 1f else -1f,
            -330 + 770 * (if (first) hills * 2 else hills * 2 - 1),
            light.slant, wood.hillsKey,
        )
        second = if (storm) !first else light.bent
        val grown = n[v.foot].coerceIn(0f, 1f)
        foot.set(if (storm && grown > 0) 900 - 210 * grown else 0f, wood.foldKey, .62f, 0f)
        near.set(0f, 0f, 30f, wood.hillsCrest)
    }

    private fun inks(light: Light, wood: LiveWood) {
        val n = light.v
        palette.fill(0f)
        for (id in 1 until BLOCKS) copy(n, v.inks + id * 4, id, 0)
        cell(0, 1).let { palette.set(wood.windowLamp, wood.doorLamp, wood.stormLamp, wood.lantern, it / 4) }
        if (!light.storm) cell(60, 2).let { p -> for (i in 0..3) palette[p + i] = BLUSH[i] }
        plain(n, v.smokeKey, 63)
        plain(n, v.smokeVeil, 61)
        copy(n, v.rainInk, 62)
        copy(n, v.sunInk, 58)
        copy(n, v.moonInk, 59)
        copy(n, v.sunPathInk, 47)
        copy(n, v.moonPathInk, 46)
        copy(n, v.lampInk, 55)
        copy(n, v.grey, 56)
        copy(n, v.black, 57)
        copy(n, v.barInk, 50)
        copy(n, v.lit, 49)
        copy(n, v.mistInk, 48)
        for (i in 0 until light.cloudCount) for (k in 0..2) copy(n, v.clouds + light.clouds[i] * LightScript.CLOUD + 3 + k * 4, i * 3 + k, 3)
        var from = v.pulls
        for (region in PULLS.indices) for (pull in 0 until PULLS[region]) {
            wipe(n, from, region, pull)
            from += PULL
        }
        if (light.storm) {
            // The dark lies over blades and slope alike.
            val slope = cell(6, WIPES + 7)
            palette.copyInto(palette, cell(3, WIPES + 9), slope, slope + 12)
            palette.fill(0f, slope, slope + 12)
        }
    }

    private fun wipe(n: FloatArray, from: Int, region: Int, pull: Int) {
        val load = n[from + 3]
        val end = n[from + 4]
        if (load == 0f && end == 0f) return
        val y0 = n[from + 5]
        val y1 = n[from + 6]
        val at = region * WIDTH + WIPES * WIDTH + pull * 3
        palette.set(n[from], n[from + 1], n[from + 2], if (load == 0f) 1e-4f else load, at)
        palette.set(end, y0, if (y0 == y1) y1 + .01f else y1, n[from + 7], at + 1)
        val turn = n[from + 8]
        val middle = if (region == WATER && pull == 2) 120f else 206f
        palette.set(if (turn == 0f) 0f else kotlin.math.tan(turn * PI.toFloat() / 180), n[from + 9], n[from + 10], middle, at + 2)
    }

    /** Level sheets of cloud come in from the sides one after the other. */
    private fun bars(amount: Float, drift: Float) {
        bars = 0
        if (amount <= .01f) return
        for (i in 0 until BARS.size / 6) {
            val b = i * 6
            var q = ((amount - BARS[b + 4] + .1f) / .35f).coerceIn(0f, 1f)
            q = q * q * (3 - 2 * q)
            if (q <= .01f) continue
            bar.set(BARS[b], BARS[b + 1], BARS[b + 2] * (.45f + .55f * q), BARS[b + 3], bars)
            bar2.set(q, -drift * BARS[b + 5] * .35f, i.toFloat(), 0f, bars)
            bars++
        }
    }

    private fun cell(x: Int, y: Int) = (y * WIDTH + x) * 4

    private fun copy(from: FloatArray, at: Int, x: Int, y: Int = 2) {
        val p = cell(x, y)
        for (i in 0..3) palette[p + i] = from[at + i]
    }

    /** An ink that has no strength of its own. */
    private fun plain(from: FloatArray, at: Int, x: Int) {
        val p = cell(x, 2)
        for (i in 0..2) palette[p + i] = from[at + i]
        palette[p + 3] = 1f
    }

    companion object {
        const val WIDTH = 72
        const val HEIGHT = 15
        /** The row of the palette where the wipes begin, as in the shader. */
        const val WIPES = 4
        const val BLOCKS = 66
        private const val PULL = 11
        private const val WATER = 6
        /** How many pulls each region has, in the order of the shader: sky, hills, far, farm, meadow, sand, water, slope, foot, straw, things. */
        private val PULLS = intArrayOf(4, 2, 3, 3, 3, 3, 4, 3, 5, 2, 1)
        /** The warm bloom low in a dry sky: density of its ink and strength. */
        private val BLUSH = floatArrayOf(.227510f, .242023f, .272693f, 1f)
        /** Side (-1 left, 1 right), height of the cut edge, reach, height of the wipe, the share it comes at, drift. */
        private val BARS = floatArrayOf(
            1f, 372f, 250f, 20f, .06f, .6f, -1f, 344f, 300f, 34f, .14f, .8f, 1f, 306f, 210f, 30f, .30f, .9f, -1f, 262f, 190f, 40f, .42f, 1f,
            1f, 214f, 330f, 64f, .55f, 1.1f, -1f, 150f, 250f, 58f, .66f, 1.2f, 1f, 92f, 300f, 70f, .78f, 1.2f, -1f, 398f, 150f, 12f, .24f, .5f,
        )

        private fun FloatArray.set(a: Float, b: Float, c: Float, d: Float, at: Int = 0) {
            this[at * 4] = a
            this[at * 4 + 1] = b
            this[at * 4 + 2] = c
            this[at * 4 + 3] = d
        }
    }
}
