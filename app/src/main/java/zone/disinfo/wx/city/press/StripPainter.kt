package zone.disinfo.wx.city.press

import android.util.Log
import java.io.IOException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import zone.disinfo.wx.sheet.SheetStrip
import zone.disinfo.wx.sheet.StripPrint

/**
 * Prints the strip of hours piece by piece. Every column stands in the light that the press has at its hour, and has the weather of it: the sky with sun, moon,
 * stars and clouds, the land of the city if it has one, with the leaves of the season, snow and lit windows, its likeness in the water, fog, and what falls.
 * Nothing in it comes from a table of the city's; without a land it is sky and weather alone.
 *
 * It holds nothing that changes, so several workers may ask it at once, and pieces that lie side by side fit: whatever is scattered over the strip has its place
 * and its chance by the hour of the year. So a house stays with its hour, too, when the hour before it is over.
 */
internal class StripPainter(
    private val numbers: CityNumbers, private val hours: Hours,
    /** The colours of a sheet at an hour. Then sky and land are printed in them and stand on dry ground, and rain in dark strokes. Null, as for every city: all of it stands in the light of the hour. */
    private val own: ((Double) -> SheetStrip?)? = null,
    /** One day by itself: then its sun hangs there once. */
    private val isAlone: Boolean = false,
    private val find: () -> StripLand?,
) : StripPrint {
    constructor(numbers: CityNumbers, hours: Hours, land: StripLand?) : this(numbers, hours, null, false, { land })

    private val lights = CityLight(numbers)
    private val lean = if (numbers.city.windFromRight) 1f else -1f

    /** Unpacked by whoever paints first. A pack whose strip is refused, or cannot be read, still has a sky. */
    private val land: StripLand? by lazy {
        try {
            find()
        } catch (e: IOException) {
            Log.w(PressHand.TAG, "No land on the strip", e)
            null
        }
    }

    /** dp of the strip after which nothing more is told; there it runs out into bare paper. */
    private val end = if (hours.until.isInfinite()) 1e9f else StripAxis.x(hours.until.toFloat())

    /** All of it with the paper at its end, in dp. */
    override val wide: Int = ceil(if (hours.until.isInfinite()) StripAxis.x(240f) else end + StripAxis.TAIL).toInt()

    /** The first dp of the strip, counted along the hours of the year. */
    private val first: Int = ((hours.day ?: 0) * 24 + floor(hours.start).toInt()) * StripAxis.HOUR

    /** [width] dp of the strip from [left] dp on, [HIGH] dp high, with [dots] to a dp. */
    override fun paint(left: Int, width: Int, dots: Float): Pixels {
        // A coarse glass has fewer dots than the wood: twice as fine, then four dots to one, and thin lines stay whole.
        if (dots < 2.2f) return halved(Sheet(left, width, dots * 2).print())
        return Sheet(left, width, dots).print()
    }

    override fun of(hours: Hours, from: Int): StripPrint = StripPainter(numbers, hours, own?.let { colours -> { hour -> colours(hour + from) } }, isAlone = true) { land }

    private fun halved(p: Pixels): Pixels {
        val w = (p.width + 1) / 2
        val h = (p.height + 1) / 2
        val src = p.dots
        val sw = p.width
        val sh = p.height
        val dst = IntArray(w * h)
        for (y in 0 until h) {
            val y0 = y * 2 * sw
            val y1 = min(y * 2 + 1, sh - 1) * sw
            val row = y * w
            for (x in 0 until w) {
                val x0 = x * 2
                val x1 = min(x0 + 1, sw - 1)
                val p00 = src[y0 + x0]
                val p10 = src[y0 + x1]
                val p01 = src[y1 + x0]
                val p11 = src[y1 + x1]
                val r = ((p00 shr 16 and 255) + (p10 shr 16 and 255) + (p01 shr 16 and 255) + (p11 shr 16 and 255) + 2) shr 2
                val g = ((p00 shr 8 and 255) + (p10 shr 8 and 255) + (p01 shr 8 and 255) + (p11 shr 8 and 255) + 2) shr 2
                val b = ((p00 and 255) + (p10 and 255) + (p01 and 255) + (p11 and 255) + 2) shr 2
                dst[row + x] = (255 shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Pixels(w, h, dst)
    }

    /** Everything that depends on the hour alone, for one dp of the strip, as one row of numbers so that neighbours mix softly: [SCALARS], [COLOURS], the sky, the inks. */
    private fun column(x: Float, out: FloatArray, at: Int, land: StripLand?) {
        val hour = StripAxis.hour(x).toDouble().coerceAtMost(max(0.0, hours.until - .02))
        val l = lights.at(hours, hour)
        val a = l.air
        val t = l.tone
        val sunny = clamp(t[Tone.Part.shade] / .85) * (1 - a.lid) * (1 - a.fog * .8) * l.day
        out[at + LID] = a.lid.toFloat()
        out[at + FEW] = (a.few * (1 - a.lid) * (1 - a.fog * .9) * (1 - a.smoke)).toFloat()
        out[at + FOG] = soft(.24, .66, a.fog).toFloat()
        out[at + RAIN] = max(a.rain, a.drizzle * .45).toFloat()
        out[at + SNOWS] = a.fall.toFloat()
        out[at + LIES] = max(a.lie, a.ice * .35).toFloat()
        out[at + BOLT] = a.bolt.toFloat()
        out[at + DAY] = l.day.toFloat()
        out[at + DARK] = l.lamp.toFloat()
        out[at + LIT] = (homes(l.clock) * l.lamp).toFloat()
        out[at + WIND] = min(.6, .12 + a.wind * .016).toFloat()
        out[at + STARS] = (clamp(1 - l.day * 3) * (1 - a.lid * 1.4).coerceAtLeast(0.0) * (1 - a.fog) * (1 - a.smoke) * (1 - .35 * l.moonUp)).toFloat()

        // Fast path for Land Sheets (`own != null`): skip all 24 discarded CityLight sky rows and Colour.rgb calls!
        val mine = own?.invoke(hour)
        if (mine != null) {
            val line = Colour.rgb(l.on(BARE, null, 1.0, line = true))
            for (k in 0..2) out[at + COLOURS + LINE * 3 + k] = line[k].toFloat()
            val snow = Colour.rgb(t.colour(Tone.Part.snow))
            for (k in 0..2) out[at + COLOURS + SNOW * 3 + k] = snow[k].toFloat()
            return sheet(mine, land, l, out, at)
        }

        val foot = t.sky(Tone.ROWS - 1)
        val line = l.on(BARE, null, 1.0, line = true)
        fun put(n: Int, lab: DoubleArray) {
            val c = Colour.rgb(lab)
            val base = at + COLOURS + n * 3
            out[base] = c[0].toFloat()
            out[base + 1] = c[1].toFloat()
            out[base + 2] = c[2].toFloat()
        }
        put(LINE, line)
        put(CLOUD, t.colour(Tone.Part.cl))
        put(SHADE, t.colour(Tone.Part.cs))
        put(SNOW, t.colour(Tone.Part.snow))
        // The big picture's fog, and a little lighter at night, or nobody would see it lie on the houses.
        put(MIST, Colour.mix(Colour.mix(foot, t.colour(Tone.Part.cl), .35), PALE, .10 + .14 * (1 - l.day)))
        val water = Colour.mix(l.on(WATER_INK, l.said("water"), 1.0), t.sky(Tone.ROWS - 4), .30)
        put(WATER_TOP, water)
        put(WATER_FOOT, Colour.mix(water, line, .55))
        put(GLOW, Colour.mix(Colour.mix(foot, PALE, .45), WARM, l.lamp * .85))
        // Rain is told in green wherever it is a mark: dark on a light sky, light on a dark one, and stronger of both where the sky is neither.
        val ground = t.sky((Tone.ROWS * .6).toInt())[0]
        put(FALLS, if (ground > .72) RAIN_ON_LIGHT else if (ground > .56) RAIN_ON_PALE else if (ground > .42) RAIN_ON_DIM else RAIN_ON_DARK)

        val sky = DoubleArray(3)
        for (row in 0 until ROWS) {
            val y = row / (ROWS - 1.0)
            // A clear sky turns from blue to pale over the roofs; under a closed cover there is little to turn.
            t.skyAt(mix(if (y < .66) .24 + .56 * (y / .66).pow(.9) else .80 + .16 * (y - .66) / .34, .52 + .36 * y, a.lid), sky)
            val c = Colour.rgb(sky)
            val base = at + SKY + row * 3
            out[base] = c[0].toFloat()
            out[base + 1] = c[1].toFloat()
            out[base + 2] = c[2].toFloat()
        }
        if (land == null) return
        val s = Season.of(land.leaves, hours, hour)
        land.layers.forEachIndexed { j, layer -> inks(land, l, layer.depth, sunny, s, out, at + INKS + j * land.inks.size * 4) }
    }

    /** The same column in the inks of a sheet: its sky from the top down, its ground far and near. Snow and night are in them already. */
    private fun sheet(mine: SheetStrip, land: StripLand?, l: Light, out: FloatArray, at: Int) {
        fun plain(ink: Int, k: Int) = (ink shr (16 - 8 * k) and 255).toFloat()
        // Not every sheet has a night for its fog and its snow. On the strip night is dark all the same, or moon and stars would stand in a bright sky.
        val bright = mine.sky.sumOf { ink -> (0..2).sumOf { plain(ink, it) * LIGHTNESS[it] } } / mine.sky.size
        val night = min(1.0, (NIGHT + (255 - NIGHT) * l.day) / max(bright, 1.0)).toFloat()
        fun part(ink: Int, k: Int) = plain(ink, k) * (1 - (1 - night) * BLUE[k])
        fun sky(y: Float, k: Int): Float {
            val x = y * (mine.sky.size - 1)
            val i = min(x.toInt(), mine.sky.size - 1)
            return part(mine.sky[i], k).let { it + (part(mine.sky[min(i + 1, mine.sky.size - 1)], k) - it) * (x - i) }
        }
        for (row in 0 until ROWS) for (k in 0..2) out[at + SKY + row * 3 + k] = sky(row / (ROWS - 1f), k)
        out[at + LIES] = 0f
        val light = (0..2).sumOf { sky(.5f, it) * LIGHTNESS[it] }
        for (k in 0..2) {
            // A cover in the sky's own two colours, and what stands before it a little darker than any of them.
            out[at + COLOURS + CLOUD * 3 + k] = sky(1f, k) * .9f + PAPER[k] * .1f * l.day.toFloat()
            out[at + COLOURS + SHADE * 3 + k] = sky(.15f, k) * .86f
            out[at + COLOURS + MIST * 3 + k] = sky(1f, k) * .6f + PAPER[k] * (.1f + .3f * l.day.toFloat())
            out[at + COLOURS + FALLS * 3 + k] = if (light > 92) DARK_STROKE[k] else PALE_STROKE[k]
        }
        if (land != null) for (j in land.layers.indices) land.inks.forEachIndexed { i, ink ->
            for (k in 0..2) out[at + INKS + (j * land.inks.size + i) * 4 + k] = part(if (i == 0) mine.far else mine.ground, k)
            out[at + INKS + (j * land.inks.size + i) * 4 + 3] = ink.load.toFloat()
        }
    }

    /** Four numbers an ink: its colour, and how much of it is there. */
    private fun inks(land: StripLand, l: Light, depth: Double, sunny: Double, s: Season, out: FloatArray, at: Int) = land.inks.forEachIndexed { i, ink ->
        var c = ink.colour
        if (ink.dull != null) c = Colour.mix(ink.dull, c, sunny)
        if (ink.autumn != null) c = Colour.mix(c, ink.autumn, s.turned)
        if (ink.winter != null) c = Colour.mix(c, ink.winter, s.bare)
        val rgb = Colour.rgb(if (ink.beam) c else l.on(c, null, depth))
        for (k in 0..2) out[at + i * 4 + k] = rgb[k].toFloat()
        out[at + i * 4 + 3] = (ink.load * if (ink.dry) 1 - s.bare else if (ink.beam) l.lamp else 1.0).toFloat()
    }

    /**
     * Where lightning stands: once in every storm, somewhere in its middle, and in a long one a second time near by. So it tells that there is a storm, and is no pattern.
     */
    private val bolts: List<Float> by lazy {
        val out = ArrayList<Float>()
        val last = min(if (hours.until.isInfinite()) 240.0 else hours.until, 400.0).toInt()
        val storms = ArrayList<IntRange>()
        for (h in 0..last) if (lights.at(hours, h.toDouble()).air.bolt >= .35) if (storms.lastOrNull()?.last == h - 1) storms[storms.lastIndex] = storms.last().first..h else storms += h..h
        for (s in storms) {
            val from = StripAxis.x(s.first.toFloat())
            val broad = StripAxis.x(s.last + 1f) - from
            val c = Dice((from + first).roundToInt(), 87)
            val x = from + broad * (.25f + .4f * c.next())
            out += x
            if (broad > 56 && c.next() < .75f) out += x + min(TWIN - 2, broad * .3f) * (.7f + .3f * c.next())
        }
        out
    }

    /** Something round that hangs in the sky. */
    internal class Disc(val x: Float, val y: Float, val radius: Float, val colour: DoubleArray, val strength: Float, val age: Double? = null)

    internal val discs: List<Disc> by lazy(::sunsAndMoons)

    /** The sun of every day three times where there is room, low as it comes up, high, and low as it goes, but on a day without an end high alone; the moon of every night once. Only where the sky lets them be seen. */
    private fun sunsAndMoons(): List<Disc> {
        val out = ArrayList<Disc>()
        val last = min(if (hours.until.isInfinite()) 240.0 else hours.until, 400.0)
        fun seen(hour: Double) = lights.at(hours, hour).air.let { clamp(1 - it.lid * 1.25) * (1 - it.fog * .95) * (1 - it.smoke * .3) }
        for (d in 0..((last + hours.start) / 24).toInt()) {
            val midnight = d * 24 - hours.start
            val day = hours.days[min(d, hours.days.lastIndex)]
            if (day.seen) {
                val rise = midnight + day.sunrise
                val set = midnight + day.sunset
                fun hang(hour: Double) {
                    val x = StripAxis.x(hour.toFloat())
                    val strength = seen(hour)
                    if (hour < .35 || hour > last - .5 || strength < .25 || out.any { isAlone && it.age == null || abs(it.x - x) < APART }) return
                    val up = sin(PI * clamp((hour - rise) / (set - rise)))
                    val low = 1 - soft(.15, .55, up)
                    val smoke = lights.at(hours, hour).air.smoke
                    // Of a day by itself only the lower part of the sky is seen.
                    out += Disc(x, if (isAlone) 22.5f else mix(22.5, 11.0, soft(0.0, .8, up)).toFloat(), (4.8 + .5 * low).toFloat(), Colour.rgb(Colour.mix(Colour.mix(HIGH_SUN, if (hour > (rise + set) / 2) EVENING_SUN else MORNING_SUN, low), RED_SUN, soft(.1, .6, smoke))), strength.toFloat())
                }
                // High where the sky is clearest within three hours of noon, and still ahead.
                val noon = max((rise + set) / 2, .9)
                if (noon < set - 1.5) hang((0..12).map { noon + (if (it % 2 == 0) it / 2 else -(it + 1) / 2) * .5 }.filter { it >= .9 && it > rise + 1.5 && it < set - 1.5 }.maxByOrNull { seen(it) - abs(it - noon) * .04 } ?: noon)
                if (day.ends) {
                    hang(set - .7)
                    hang(rise + .5)
                }
            }
            if (hours.nights.isEmpty()) continue
            // Of the moon only what the dark lets shine.
            val night = hours.nights[min(d, hours.nights.lastIndex)]
            val next = hours.days[min(d + 1, hours.days.lastIndex)]
            val from = max(night.from, if (day.seen) day.sunset + .8 else 12.0)
            val to = min(night.to, if (next.seen) next.sunrise + 23.2 else 36.0)
            if (to - from < 1 || night.age < .04 || night.age > .96) continue
            // Not under the name of the day that begins at midnight, which the first days have.
            val name = StripAxis.x((midnight + 24).toFloat()).let { if (midnight + 24 in 0.0..NAMED) it - 9..it + 54 else 0f..0f }
            val hour = listOf(.5, .35, .65, .2, .8, .1, .9).map { midnight + mix(from, to, it) }.filter { it > .35 && it < last - .5 && StripAxis.x(it.toFloat()) !in name }.maxByOrNull { seen(it) } ?: continue
            val strength = seen(hour)
            val up = sin(PI * clamp((hour - midnight - night.from) / (night.to - night.from)))
            val x = StripAxis.x(hour.toFloat())
            if (strength >= .25 && out.none { abs(it.x - x) < 14 }) out += Disc(x, mix(21.0, 10.5, up).toFloat(), 4.1f, Colour.rgb(Colour.mix(LOW_MOON, MOON, soft(.1, .5, up))), strength.toFloat(), night.age)
        }
        return out
    }

    /** One piece while it is printed. Colours are written ones, 0 to 255, for so the web page's strip was mixed. */
    private inner class Sheet(private val left: Int, width: Int, private val dots: Float) {
        private val w = ceil(width * dots).toInt()
        private val h = ceil(HIGH * dots).toInt()
        private val out = FloatArray(w * h * 3)
        private val wood = land
        private val many = INKS + (wood?.let { it.layers.size * it.inks.size * 4 } ?: 0)
        /** A row of [column] for each dot across. */
        private val across = FloatArray(w * many)
        /** Where a dot across lies on the band of the land, in dp of all hours. */
        private val along = left + first - StripAxis.PIN.toInt()

        init {
            // Sample every 2 dp and linearly fill odd dp before the 13-dp Gaussian blur (visually identical, 2x faster).
            val from = left - SOFT
            val all = width + 2 * SOFT + 2
            val raw = FloatArray(all * many)
            var i = 0
            while (i < all) {
                column(from + i.toFloat(), raw, i * many, wood)
                i += 2
            }
            if ((all - 1) and 1 == 1) column(from + (all - 1).toFloat(), raw, (all - 1) * many, wood)
            var j = 1
            while (j < all - 1) {
                val p = (j - 1) * many
                val m = j * many
                val q = (j + 1) * many
                for (n in 0 until many) raw[m + n] = (raw[p + n] + raw[q + n]) * .5f
                j += 2
            }
            val soft = FloatArray((width + 2) * many)
            for (col in 0 until width + 2) for (d in -SOFT..SOFT) {
                val share = SHARES[d + SOFT]
                val a = (col + SOFT + d).coerceIn(0, all - 1) * many
                val dst = col * many
                for (n in 0 until many) soft[dst + n] += raw[a + n] * share
            }
            for (x in 0 until w) {
                val at = (x + .5f) / dots
                val idx = min(at.toInt(), width)
                val f = at - idx
                val inv = 1f - f
                val s0 = idx * many
                val s1 = (idx + 1) * many
                val dst = x * many
                for (n in 0 until many) across[dst + n] = soft[s0 + n] * inv + soft[s1 + n] * f
            }
        }

        private fun dp(x: Int) = left + (x + .5f) / dots

        private fun lay(x: Int, y: Int, column: Int, colour: Int, share: Float) {
            if (share <= 0) return
            val i = (y * w + x) * 3
            val c = column * many + colour
            val s = min(1f, share)
            for (k in 0..2) out[i + k] += (across[c + k] - out[i + k]) * s
        }

        private fun lay(x: Int, y: Int, r: Float, g: Float, b: Float, share: Float) {
            if (share <= 0) return
            val i = (y * w + x) * 3
            val s = min(1f, share)
            out[i] += (r - out[i]) * s
            out[i + 1] += (g - out[i + 1]) * s
            out[i + 2] += (b - out[i + 2]) * s
        }

        fun print(): Pixels {
            sky()
            if (wood != null) {
                val water = (WATER * dots).toInt().coerceIn(0, h)
                wood.layers.forEachIndexed { j, l -> if (!l.mirror) layer(l.wood, INKS + j * wood.inks.size * 4, along, 0.0, 0, w, wrap = true) }
                if (own == null) water(water, wood)
                wood.layers.forEachIndexed { j, l -> if (l.mirror) layer(l.wood, INKS + j * wood.inks.size * 4, along, 0.0, 0, w, wrap = true) }
            }
            fog()
            wood?.afloat?.let { afloat(it, wood) }
            falls()
            if (left + w / dots > end + 8) runOut()
            return Pixels(w, h, IntArray(w * h) { i -> (255 shl 24) or (byte(out[i * 3]) shl 16) or (byte(out[i * 3 + 1]) shl 8) or byte(out[i * 3 + 2]) })
        }

        private fun sky() {
            for (y in 0 until h) {
                val at = (y + .5f) / dots
                val row = min(at / SKY_FOOT, .9999f) * (ROWS - 1)
                val i = row.toInt()
                val f = row - i
                val grain = grain(at)
                for (x in 0 until w) {
                    val a = x * many + SKY + i * 3
                    // The wood of the block shows in the sky as in the big picture, only just.
                    val g = 1 + .007f * grain(dp(x), grain)
                    for (k in 0..2) out[(y * w + x) * 3 + k] = (across[a + k] * (1 - f) + across[a + 3 + k] * f) * g
                }
            }
            stars()
            for (d in discs) disc(d)
            fair()
            cover()
        }

        /* The grain of the wood: long soft streaks along the strip, another one every third of a dp. */
        private fun grain(y: Float) = floor(y * 3).toInt()

        private fun grain(x: Float, row: Int): Float {
            val u = (x + first) / 6f
            val i = floor(u).toInt()
            val f = u - i
            return ((chance(i, row) * (1 - f) + chance(i + 1, row) * f) * 2 - 1) * 1.6f
        }

        /** Small ones, close to each other and far apart. */
        private fun stars() = scatter(2.4f, 2.4f, 11) { x, c ->
            val strength = at(x, STARS)
            if (strength < .25f || c.next() > .8f * strength) return@scatter
            val y = 2.5f + 18 * c.next().pow(1.3f)
            val r = if (c.next() < .1f) .42f else .27f
            spot(x, y, r, 238f, 229f, 203f, .55f + .4f * c.next())
        }

        private fun disc(d: Disc) {
            val halo = d.radius * 2.1f
            within(d.x, d.y, halo) { x, y, far, dx, dy ->
                val (r, g, b) = d.colour
                if (d.age == null) lay(x, y, r.toFloat(), g.toFloat(), b.toFloat(), .16f * d.strength * clamp(1 - (far - d.radius) / (halo - d.radius)).pow(2))
                var share = (d.radius - far) * dots + .5f
                if (d.age != null && share > 0) {
                    // The edge between light and dark goes from right to left over it, and comes back on the other side.
                    val half = kotlin.math.sqrt(max(0f, d.radius * d.radius - dy * dy))
                    val edge = kotlin.math.cos(2 * PI * d.age).toFloat() * half
                    share = min(share, (if (d.age < .5) dx - edge else -edge - dx) * dots + .5f)
                }
                lay(x, y, r.toFloat(), g.toFloat(), b.toFloat(), clamp(share) * d.strength)
            }
        }

        /** Small clouds of a fair sky: a flat foot, heaps on it, and shade under them. */
        private fun fair() = scatter(34f, 12f, 23) { x, c ->
            val few = at(x, FEW)
            if (c.next() > few * 1.15f - .12f) return@scatter
            val half = 4.5f + 6 * c.next() * (.5f + few)
            val foot = 12 + 11 * c.next()
            val heaps = List(4) { i -> floatArrayOf(x + half * (-.62f + .42f * i + .1f * c.next()), half * (if (i == 1 || i == 2) .34f + .16f * c.next() else .22f + .08f * c.next())) }
            val near = columnOf(x)
            for (py in rows(foot - half, foot + 1)) for (px in columns(x - half - 1, x + half + 1)) {
                val dx = dp(px)
                val dy = (py + .5f) / dots
                var inside = -9f
                for ((hx, r) in heaps) inside = max(inside, r - hypot((dx - hx) * .8f, dy - foot + r * .35f))
                val cut = min(inside, foot - dy)
                val share = clamp(cut * dots + .5f)
                if (share <= 0) continue
                lay(px, py, px, COLOURS + CLOUD * 3, share * .92f)
                // The shade lies in the lower part, with a cut edge.
                val dark = foot - half * .13f - .5f * sin((dx - x) * 1.3f)
                lay(px, py, near, COLOURS + SHADE * 3, share * .7f * clamp((dy - dark) * dots + .5f))
            }
        }

        /** The closed cover: a heavy edge in lobes, and a second one behind it, paler and lower. */
        private fun cover() {
            for (x in 0 until w) {
                val lid = across[x * many + LID]
                if (lid < .1f) continue
                val u = dp(x) + first
                val l = soft(.12, .95, lid.toDouble()).toFloat()
                val low = 3 * wave(u / 62, 9) + .35f * wave(u / 1.3f, 4)
                val edge = -4 + l * (12 + low + lobes(u, 14f, 5) * (.35f + .65f * l))
                val back = -4 + l * (17.5f + 2.5f * wave(u / 47, 31) + lobes(u + 7, 19f, 6) * .7f)
                for (y in 0 until min(h, ceil((max(edge, back) + 1) * dots).toInt())) {
                    val at = (y + .5f) / dots
                    val g = grain(dp(x), grain(at)) * .05f
                    lay(x, y, x, COLOURS + CLOUD * 3, clamp((back - at) * dots + .5f) * (.34f + g))
                    lay(x, y, x, COLOURS + SHADE * 3, clamp((edge - at) * dots + .5f) * (.80f + g - .16f * clamp(1 - at / 14)))
                    // A sliver of light left standing just over the edge.
                    if (edge > 4) lay(x, y, x, COLOURS + CLOUD * 3, .35f * clamp(1 - abs(at - edge + .75f + .5f * wave(u / 5, 77)) * 3.2f) * soft(.45, .7, chance(floor(u / 4.3f).toInt(), 78).toDouble()).toFloat())
                }
            }
        }

        private fun water(from: Int, land: StripLand) {
            for (y in from until h) {
                val at = (y + .5f) / dots
                val deep = soft(WATER + 1.5, HIGH - 3.0, at.toDouble()).toFloat()
                val row = grain(at)
                // What stands on the bank lies in the water, broken into strokes.
                val up = 2 * WATER.toFloat() - at - .9f
                val drift = .75f * sin(at * 5.1f) + .5f * sin(at * 11.3f)
                val fades = .50f * (1 - soft(WATER + 1.0, HIGH - 1.0, at.toDouble()).toFloat()) * if (row % 4 == 0) .25f else 1f
                for (x in 0 until w) {
                    lay(x, y, x, COLOURS + WATER_TOP * 3, 1f)
                    lay(x, y, x, COLOURS + WATER_FOOT * 3, deep)
                    val g = 1 + .035f * grain(dp(x), row)
                    val i = (y * w + x) * 3
                    for (k in 0..2) out[i + k] *= g
                    val v = floor(up * land.dots).toInt()
                    if (v < 0) continue
                    val u = floor(((dp(x) - left + along + drift) * land.dots)).toInt().mod(land.long * land.dots)
                    land.layers.forEachIndexed { j, l ->
                        if (!l.mirror || v >= l.wood.height) return@forEachIndexed
                        val d = v * l.wood.width + u
                        val ink = l.wood.ink[d].toInt() and 255
                        if (ink == 0) return@forEachIndexed
                        val c = INKS + (j * land.inks.size + ink - 1) * 4
                        if (!land.inks[ink - 1].beam) lay(x, y, x, c, (l.wood.load[d].toInt() and 255) / 255f * fades * across[x * many + c + 3])
                    }
                }
            }
            // By day short cut ripples, after dark what the windows leave on the water.
            scatter(.8f, .8f, 41) { x, c ->
                val lit = at(x, DARK)
                val dim = 1 - .7f * at(x, FOG)
                if (c.next() > (.30f + .34f * lit) * dim) return@scatter
                val y = WATER.toFloat() + 1.6f + c.next().pow(1.15f) * 11
                val half = (.5f + 1.4f * c.next()) * (1 + .25f * min(1f, at(x, RAIN)))
                val near = columnOf(x) * many + COLOURS + GLOW * 3
                stroke(x - half, y, x + half, y, .34f, across[near], across[near + 1], across[near + 2], .26f + .26f * lit)
            }
        }

        /**
         * A sheet of wood over the piece, softly between its dots. [ink]: where the colours of its inks begin in a row; [from]: which dp of it lies at the left edge.
         */
        private fun layer(wood: StripLand.Wood, ink: Int, from: Int, top: Double, x0: Int, x1: Int, wrap: Boolean, shift: Float = 0f, column: Int = -1) {
            val land = this.wood ?: return
            val d = land.dots
            for (y in max(0, floor(top * dots).toInt()) until min(h, ceil((top + wood.height.toDouble() / d) * dots).toInt())) {
                val ty = ((y + .5f) / dots - top.toFloat()) * d - .5f
                val v = floor(ty).toInt()
                val fy = ty - v
                for (x in x0 until x1) {
                    val tx = (from + (x + .5f) / dots + shift) * d - .5f
                    val u = floor(tx).toInt()
                    val fx = tx - u
                    val here = (if (column < 0) x else column) * many
                    var r = 0f
                    var g = 0f
                    var b = 0f
                    var load = 0f
                    var line = 0f
                    var pane = 0f
                    var shine = 0f
                    val lie = across[here + LIES]
                    val lit = across[here + LIT] * StripLand.PANES
                    for (k in 0..3) {
                        val yy = v + (k shr 1)
                        var xx = u + (k and 1)
                        if (yy < 0 || yy >= wood.height) continue
                        if (wrap) xx = xx.mod(wood.width) else if (xx < 0 || xx >= wood.width) continue
                        val share = (if (k and 1 == 0) 1 - fx else fx) * (if (k < 2) 1 - fy else fy)
                        if (share <= 0) continue
                        val i = yy * wood.width + xx
                        val n = wood.ink[i].toInt() and 255
                        if (n > 0) {
                            val c = here + ink + (n - 1) * 4
                            val s = share * (wood.load[i].toInt() and 255) / 255f * across[c + 3]
                            if (s > 0) {
                                val takes = land.inks[n - 1].takes.toFloat()
                                // On roofs and ground all over, on everything else along the upper edge, deeper with the snow.
                                var white = 0f
                                if (lie > .02f && takes > 0) {
                                    val under = wood.under[i].toInt()
                                    white = max(clamp((takes - .5f) * 2) * clamp(lie * 1.3f) * .92f, if (under == 0) 0f else clamp(lie * 3.4f + .4f - (under - 1)) * clamp(lie * 5))
                                }
                                val snow = here + COLOURS + SNOW * 3
                                r += s * (across[c] + (across[snow] - across[c]) * white)
                                g += s * (across[c + 1] + (across[snow + 1] - across[c + 1]) * white)
                                b += s * (across[c + 2] + (across[snow + 2] - across[c + 2]) * white)
                                load += s
                            }
                        }
                        if (wood.line != null) line += share * (wood.line[i].toInt() and 255) / 255f
                        if (wood.pane != null) {
                            val s = share * (wood.pane[i].toInt() and 255) / 255f
                            if (s > 0) if ((wood.number!![i].toInt() and 255) <= lit) shine += s else pane += s
                        }
                    }
                    if (load > 0) lay(x, y, r / load, g / load, b / load, load)
                    if (pane > 0) lay(x, y, here / many, COLOURS + LINE * 3, pane * .42f)
                    if (shine > 0) lay(x, y, 252f, 204f, 112f, shine)
                    if (line > 0) lay(x, y, here / many, COLOURS + LINE * 3, line * .88f)
                }
            }
        }

        /** On the water a cloth with a cut edge; steeples stand out of it, and the lamps shine through. */
        private fun fog() {
            for (x in 0 until w) {
                val fog = across[x * many + FOG]
                if (fog < .02f) continue
                val u = dp(x) + first
                val top = 48 - 17 * fog + 2.4f * wave(u / 21, 410) + 1.4f * wave(u / 6, 460) - .4f * lobes(u, 14f, 5)
                val i0 = floor((top - 1) * dots).toInt().coerceIn(0, h)
                for (y in i0 until h) {
                    val at = (y + .5f) / dots
                    val share = clamp((at - top) * dots + .5f) * min(1f, fog * 1.7f) * (.88f + .012f * grain(dp(x), grain(at)))
                    val warm = if (wood == null) 0f else across[x * many + DARK] * wood.glow(u - StripAxis.PIN, at)
                    lay(x, y, x, COLOURS + MIST * 3, share)
                    if (warm > 0) lay(x, y, 246f, 206f, 140f, min(.7f, warm) * fog)
                    lay(x, y, x, COLOURS + CLOUD * 3, .5f * fog * clamp(1 - abs(at - top) * 3.4f))
                }
            }
        }

        /** Whoever is on the water at this hour of the day and in this weather. */
        private fun afloat(a: StripLand.Afloat, land: StripLand) {
            val mean = (a.from + a.to) / 2
            scatter(mean.toFloat(), ((a.to - a.from) / 2).toFloat(), 51, reach = 60f) { x, c ->
                val near = columnOf(x)
                if (at(x, RAIN) > .02f || at(x, SNOWS) > .02f || at(x, FOG) > .3f || at(x, BOLT) > 0 || at(x, WIND) > .5f || at(x, LIES) > .1f) return@scatter
                val hour = StripAxis.hour(x).toDouble()
                val clock = hours.clock(hour)
                val warm = hours.temperature(hour) ?: 60.0
                val out = a.list.filter { clock >= it.clock[0] && clock < it.clock[1] && warm >= it.from }
                if (out.isEmpty()) return@scatter
                var ticket = (c.next() * out.sumOf { it.often }).toInt()
                val b = out.first { ticket -= it.often; ticket < 0 }
                val x0 = x - (b.wide / 2).toFloat()
                val all = columns(x0, x0 + b.wide.toFloat())
                if (all.isEmpty()) return@scatter
                // Its colours are those of the nearest layer, in the light of the hour in its middle.
                layer(a.wood, INKS + (land.layers.size - 1) * land.inks.size * 4, 0, a.top + c.next() * 1.6 - .8, all.first, all.last + 1, wrap = false, shift = left - x0 + b.x.toFloat(), column = near)
            }
        }

        private fun falls() {
            // Two strokes at the most in a third of a dp, long and slanting with the wind.
            scatter(.36f, .36f, 61, reach = 14f) { x, c ->
                val rain = at(x, RAIN)
                val go = c.next()
                if (rain < .03f || go > rain.pow(.6f) * .62f) return@scatter
                val long = (5.5f + 8.5f * c.next()) * (.55f + .45f * min(1f, rain * 1.6f))
                val y = lid(x) + c.next() * (WATER.toFloat() + 2 - lid(x)) - 2
                val near = columnOf(x) * many + COLOURS + FALLS * 3
                stroke(x, y, x + lean * -long * at(x, WIND), min(y + long, WATER.toFloat() + 4), if (c.next() < .7f) .30f else .44f, across[near], across[near + 1], across[near + 2], (.58f + .30f * c.next()) * min(1f, .55f + rain))
            }
            scatter(.3f, .3f, 71, reach = 3f) { x, c ->
                val snow = at(x, SNOWS)
                val go = c.next()
                if (snow < .03f || go > snow * .62f) return@scatter
                val y = lid(x) - 5 + c.next() * (WATER.toFloat() + 6 - lid(x))
                val day = at(x, DAY)
                val v = 214 + 38 * day
                spot(x, y, .30f + .48f * c.next().pow(2.2f), v, v + 1, v + 3 * (1 - day), .72f + .22f * c.next())
            }
            for ((n, x) in bolts.withIndex()) {
                if (x < left - 24 || x > left + w / dots + 24) continue
                val c = Dice((x + first).roundToInt(), 81)
                // The second of a storm is a small one behind it.
                val big = if (n > 0 && x - bolts[n - 1] < TWIN) .55f + .2f * c.next() else .85f + .25f * c.next()
                var px = x
                var py = lid(x) - 1 + 2 * c.next()
                val foot = py + (WATER.toFloat() - 3 - py) * min(1f, big)
                var i = 0
                val fork = 1 + (3 * c.next()).toInt()
                while (py < foot) {
                    val nx = px + big * ((if (i % 2 == 0) 1 else -1) * (1 + 3.2f * c.next()) - .9f + 1.6f * c.next())
                    val ny = min(foot, py + big * (2.4f + 4.2f * c.next()))
                    val wide = big * (.95f - .55f * (py / foot))
                    stroke(px, py, nx, ny, wide, 255f, 244f, 206f, .95f)
                    if (i == fork) stroke(nx, ny, nx + (if (c.next() < .5f) -3.8f else 3.4f) * big, ny + 4.4f * big, .34f, 255f, 244f, 206f, .8f)
                    px = nx
                    py = ny
                    i++
                }
            }
        }

        /** Where the cover ends above a place, roughly. */
        private fun lid(x: Float) = 4 + 9 * at(x, LID)

        /** After the last hour that is told the colour runs out in rough strokes, and of the land there is only the drawing. */
        private fun runOut() {
            val bank = wood?.layers.orEmpty().filter { it.mirror && it.wood.line != null }.map { it.wood }
            for (y in 0 until h) {
                val at = (y + .5f) / dots
                val row = grain(at)
                val rough = (chance(row, 91) + chance(row - 1, 91) + chance(row + 1, 91) - 1.5f) * 6 + 5 * sin(at / 9)
                for (x in 0 until w) {
                    val u = dp(x) - end
                    val paper = soft(9.0, 78.0, (u + rough + 1.6f * grain(dp(x), row)).toDouble()).toFloat()
                    if (paper <= 0) continue
                    val g = 1 + .012f * grain(dp(x), row)
                    lay(x, y, 226 * g, 216 * g, 188 * g, paper)
                    for (l in bank) {
                        val v = floor(at * wood!!.dots).toInt()
                        if (v >= l.height) continue
                        val i = v * l.width + floor((dp(x) - left + along) * wood.dots).toInt().mod(l.width)
                        lay(x, y, 58f, 66f, 74f, paper * .6f * (1 - soft(120.0, 230.0, u.toDouble()).toFloat()) * (l.line!![i].toInt() and 255) / 255f)
                    }
                }
            }
        }

        /* ------------------------------------------------------------ the tools */

        private fun columnOf(x: Float) = floor((x - left) * dots).toInt().coerceIn(0, w - 1)

        /** A number of the hour at [x]. Beyond the edge of the piece it is asked for anew, so that what hangs over from there is what the next piece has. */
        private fun at(x: Float, what: Int): Float {
            val i = floor((x - left) * dots).toInt()
            if (i in 0 until w) return across[i * many + what]
            return beside.getOrPut(floor(x).toInt()) { FloatArray(many).also { column(x, it, 0, wood) } }[what]
        }

        private val beside = HashMap<Int, FloatArray>()

        private fun columns(from: Float, to: Float) = max(0, floor((from - left) * dots).toInt())..min(w - 1, ceil((to - left) * dots).toInt())

        private fun rows(from: Float, to: Float) = max(0, floor(from * dots).toInt())..min(h - 1, ceil(to * dots).toInt())

        /** Calls for one place in every [step] dp, moved by up to [play] to both sides, always the same for the same hour of the year. */
        private fun scatter(step: Float, play: Float, seed: Int, reach: Float = 24f, what: (Float, Dice) -> Unit) {
            val from = floor((left + first - reach - play) / step).toInt()
            val to = ceil((left + first + w / dots + reach + play) / step).toInt()
            for (i in from..to) {
                val dice = Dice(i, seed)
                val x = (i + .5f) * step + (dice.next() * 2 - 1) * play - first
                if (x > 0 && x < end) what(x, dice)
            }
        }

        private inline fun within(x: Float, y: Float, radius: Float, what: (Int, Int, Float, Float, Float) -> Unit) {
            for (py in rows(y - radius, y + radius)) for (px in columns(x - radius, x + radius)) {
                val dx = dp(px) - x
                val dy = (py + .5f) / dots - y
                val far = hypot(dx, dy)
                if (far < radius + 1) what(px, py, far, dx, dy)
            }
        }

        private fun spot(x: Float, y: Float, radius: Float, r: Float, g: Float, b: Float, share: Float) =
            within(x, y, radius + .5f) { px, py, far, _, _ -> lay(px, py, r, g, b, clamp((radius - far) * dots + .5f) * share) }

        /** A straight cut, thinner towards its ends. */
        private fun stroke(x0: Float, y0: Float, x1: Float, y1: Float, wide: Float, r: Float, g: Float, b: Float, share: Float) {
            val dx = x1 - x0
            val dy = y1 - y0
            val long = max(1e-3f, dx * dx + dy * dy)
            for (py in rows(min(y0, y1) - wide, max(y0, y1) + wide)) for (px in columns(min(x0, x1) - wide, max(x0, x1) + wide)) {
                val ax = dp(px) - x0
                val ay = (py + .5f) / dots - y0
                val t = clamp((ax * dx + ay * dy) / long)
                val far = hypot(ax - dx * t, ay - dy * t)
                val half = wide * (.30f + .34f * sin(PI.toFloat() * (.12f + .76f * t)))
                lay(px, py, r, g, b, min(clamp((half - far) * dots + .5f), wide * dots * 1.1f) * share)
            }
        }
    }

    /** Chance that belongs to a place. */
    private class Dice(private val i: Int, private var n: Int) {
        fun next(): Float = chance(i, n).also { n += 1009 }
    }

    companion object {
        /** Dp. The page wipes the lowest ten of them away. */
        const val HIGH = 60
        /** Dp down to the edge of the water. */
        const val WATER = 45.0

        /** How far an hour reaches over into its neighbours, dp to both sides. */
        private const val SOFT = 6
        private val SHARES = FloatArray(2 * SOFT + 1) { kotlin.math.exp(-((it - SOFT) / 3.2f).let { d -> d * d }) }.let { all -> val sum = all.sum(); FloatArray(all.size) { all[it] / sum } }
        /** Two bolts of one storm stand closer than so many dp. */
        private const val TWIN = 30f
        /** The last midnight that has a name over it. */
        private const val NAMED = 60.0
        /** Suns stand at least so far from each other. */
        private const val APART = 32f

        /* One row of numbers for a column: what there is of each, then colours of three, then the sky, then the inks of every layer with four. */
        private const val LID = 0
        private const val FEW = 1
        private const val FOG = 2
        private const val RAIN = 3
        private const val SNOWS = 4
        private const val LIES = 5
        private const val BOLT = 6
        private const val DAY = 7
        private const val DARK = 8
        private const val LIT = 9
        private const val WIND = 10
        private const val STARS = 11
        private const val SCALARS = 12
        private const val COLOURS = SCALARS
        private const val LINE = 0
        private const val CLOUD = 1
        private const val SHADE = 2
        private const val SNOW = 3
        private const val MIST = 4
        private const val WATER_TOP = 5
        private const val WATER_FOOT = 6
        private const val GLOW = 7
        private const val FALLS = 8
        private const val SKY = COLOURS + 9 * 3
        private const val ROWS = 24
        private const val INKS = SKY + ROWS * 3
        private const val SKY_FOOT = 46f

        private val LIGHTNESS = doubleArrayOf(.299, .587, .114)
        /** So light, of 255, is the sky of the strip at most when no day is left; and the night takes less of the blue. */
        private const val NIGHT = 58.0
        private val BLUE = floatArrayOf(1f, .97f, .86f)
        private val PAPER = floatArrayOf(238f, 229f, 203f)
        private val DARK_STROKE = floatArrayOf(44f, 54f, 62f)
        private val PALE_STROKE = floatArrayOf(196f, 207f, 214f)

        private val BARE = Colour.lab("#f1ead6")
        private val PALE = Colour.lab("#eee5cb")
        private val WARM = Colour.lab("#f6be68")
        private val WATER_INK = Colour.lab("#7b8278")
        private val RAIN_ON_LIGHT = Colour.lab("#154727")
        private val RAIN_ON_PALE = Colour.lab("#0c3018")
        private val RAIN_ON_DIM = Colour.lab("#bae2c5")
        private val RAIN_ON_DARK = Colour.lab("#98c8a6")
        private val HIGH_SUN = Colour.lab("#face62")
        private val MORNING_SUN = Colour.lab("#f4b046")
        private val EVENING_SUN = Colour.lab("#ec783e")
        private val RED_SUN = Colour.lab("#d2472c")
        private val MOON = Colour.lab("#f3e9cb")
        private val LOW_MOON = Colour.lab("#efc98a")

        /** How many windows are lit at [clock] where it is dark: a town goes to bed and gets up. */
        private fun homes(clock: Double): Double {
            var i = 0
            while (HOMES[i + 1].first < clock) i++
            val (a, b) = HOMES[i] to HOMES[i + 1]
            return a.second + (b.second - a.second) * (clock - a.first) / (b.first - a.first)
        }

        private val HOMES = listOf(0.0 to .20, 1.0 to .11, 3.0 to .07, 5.0 to .11, 6.0 to .24, 7.5 to .30, 9.0 to .22, 16.0 to .26, 17.5 to .42, 19.5 to .52, 22.0 to .46, 23.0 to .32, 24.0 to .20)

        /** Chance numbers 0 to 1 that belong to two whole numbers. */
        private fun chance(x: Int, seed: Int): Float {
            var n = x * 374761393 + seed * 668265263
            n = (n xor (n ushr 13)) * 1274126177
            n = (n xor (n ushr 16)) * -2048144789
            return ((n xor (n ushr 13)) ushr 8) / 16777216f
        }

        /** A soft line that wanders between -1 and 1. */
        private fun wave(x: Float, seed: Int): Float {
            val i = floor(x).toInt()
            val f = (x - i).let { it * it * (3 - 2 * it) }
            return (chance(i, seed) * (1 - f) + chance(i + 1, seed) * f) * 2 - 1
        }

        /** The bellies of a cloud, one in about [size] dp: how far they hang down. */
        private fun lobes(x: Float, size: Float, seed: Int): Float {
            val i = floor(x / size).toInt()
            var most = 0f
            for (k in i - 1..i + 1) {
                val middle = (k + .3f + .4f * chance(k, seed)) * size
                val half = size * (.55f + .45f * chance(k, seed + 100))
                val t = (x - middle) / half
                if (abs(t) < 1) most = max(most, (1.6f + 3.6f * chance(k, seed + 200)) * (1 - t * t).pow(.62f))
            }
            return most
        }

        private fun clamp(v: Float) = if (v < 0) 0f else if (v > 1) 1f else v

        private fun byte(v: Float) = (v + .5f).toInt().coerceIn(0, 255)
    }
}
