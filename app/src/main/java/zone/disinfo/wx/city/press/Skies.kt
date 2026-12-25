package zone.disinfo.wx.city.press

import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/*
 * What only cities for engine 2 have: clouds of their own, fronts and windows one by one. The numbers of the pack are in [Story] and [CityNumbers]; here
 * stands what they are at one moment, as the last pass takes it, and what the hand lays on the chip for them once.
 */

/** Where in the palette these things have their dots. The rows below 5 and the wipes from row 8 on are those of every city. */
internal object PaletteDots {
    const val ROW = 4
    /** Clouds, [CLOUD] dots each. */
    const val CLOUDS = 0
    const val CLOUD = 8
    /** While a change of weather goes over the sheet: wx1 wx2 wx3 Kcl Kcs Kfog Kline Ksnow Kflake of the light behind it, then strength of the sun, moonk, thunder. */
    const val BEHIND = 96
    const val RIM = 106
    /** Fronts, [FRONT] dots each. */
    const val FRONTS = 108
    const val FRONT = 3
    /**
     * What falls and what every city may say for itself: the ink of the strokes | how close they stand | the low sun in a wet street and its colour | shafts of rain and how it falls
     * between them | the clock of all that falls | how sky, snow, fog and steam are laid, where the steam rises, its ink | stars, one a dot | seams, rims, depth of the strokes.
     */
    const val RAIN = 160
    const val STROKES = 161
    const val LOW_SUN = 162
    const val SHAFTS = 164
    const val FALL_CLOCK = 166
    const val HAND = 167
    const val STARS = 170
    const val SEAMS = 182
    /** Drawing line and bare paper by flat, and the same behind a change of weather. */
    const val LINES = 200
    const val BARES = 230
    const val LINES_BEHIND = 120
    const val BARES_BEHIND = 140
    /** Rows: an ink behind a front, its manner there with the number of the front in the fourth place, the sky behind it; the light of every window. */
    const val INKS_BEHIND = 5
    const val MANNERS_BEHIND = 6
    const val SKY_BEHIND = 7
    const val PANES = 24
    /** Kind of an ink that asks which window it is. */
    const val PANE_KIND = 10
    /** Kind of an ink that is not printed: its load says how far the light of a lamp has come. */
    const val CAST_KIND = 12
    /** Kind of a lit pane that has a colour of its own. */
    const val OWN_VEIL_KIND = 11
}

/** A cloud of the city's own at one moment, [SKIES.at] of the kit. */
internal class CloudNow(
    /** Place in [Story.clouds]. */
    val place: Int,
    /** The number of the flat it lies over, 0 in the sky. */
    val over: Int,
    /** Eight dots of the palette: place, 1/size, strength | where on the sheet, size | dots a unit, flat, reach, manner | front of a bank | body, tear | second ink, load | edge, strength | its width, seed, fades. */
    val dots: FloatArray,
)

/** A front at one moment, [FRONTS.at] of the kit. Of several the one that divides two weathers is the first. */
internal class FrontNow(
    /** Place in [Story.fronts]; an ink obeys it if [InkFacts.fronts] names it. */
    val place: Int,
    val facts: FrontFacts,
    /** Three dots of the palette, as [frontDots] makes them. */
    val dots: FloatArray,
    /** Density and width of the band of light along it; null without. */
    val rim: FloatArray? = null,
)

/** A window at one moment: how much it burns, 0 where nobody is up, and its colour (OKLab). */
internal class PaneNow(val on: Double, val how: Lit = Lit.Plain, val colour: DoubleArray? = null)

/** Which of the city's own clouds and fronts there are in a light, and how: `SKIES.at` and `FRONTS.at` of the kit. */
internal class CitySkies(private val numbers: CityNumbers, private val windows: CityWindows) {
    private val story = numbers.story
    private val flatOf = numbers.flats.withIndex().associate { it.value.name to it.index + 1 }
    /** The key of an ink of a cloud, as a light may name it. */
    private val keys = story.clouds.map { k -> INKS.map { "${numbers.skies[k.sky].name}.$it" } }

    /**
     * What a cloud or a front goes by: hours of the page in the story; the amount of its weathers, 0 to 1, which grows from nought as they come; or hours of the clock,
     * before (-) or after sunrise or sunset. Null: it is not there.
     */
    private fun way(a: Light, cue: Cue): Double? {
        val told = a.story != null
        if (cue.story != null && cue.story != told) return null
        if (cue.weathers != null) {
            val much = cue.weathers.maxOfOrNull { a.air.has[it] ?: 0.0 } ?: 0.0
            if (much <= 0) return null
            if (cue.by == null) return much
        } else if (!told && cue.by == null) return null
        val from = when (cue.by) {
            null -> return a.hour
            Clockwork.Clock -> return a.clock
            Clockwork.Sunrise -> a.sunlight.sunrise
            Clockwork.Sunset -> a.sunlight.sunset
        }
        val v = a.skyClock - from
        return if (v > 12) v - 24 else if (v < -12) v + 24 else v
    }

    /** From back to front; what is too much is left out. */
    fun clouds(a: Light, step: Double, slide: Double = 1.0): List<CloudNow> {
        if (story.clouds.isEmpty()) return emptyList()
        val out = ArrayList<CloudNow>()
        for ((i, k) in story.clouds.withIndex()) {
            if (out.size == PressFrame.SKIES) break
            val v = way(a, k.cue) ?: continue
            val at = if (k.at == null) WHERE_DRAWN else wayAt(k.at, v, hold = k.cue.weathers != null && k.cue.by == null) ?: continue
            var strength = at[2] * k.strength
            val gone = k.bank?.let { wayAt(it.go, v, hold = true)!![0] } ?: 0.0
            if (strength <= .003 || k.bank != null && gone <= 0) continue
            if (k.dark != null) strength *= mix(1.0, k.dark, 1 - a.day)
            val sky = numbers.skies[k.sky]
            val over = k.over?.let { flatOf[it] } ?: 0
            val flat = numbers.flats.getOrNull(over - 1)
            val told = k.inks?.let { inksAt(it, v) }
            val dots = FloatArray(PaletteDots.CLOUD * 4)
            fun put(dot: Int, x: Double, y: Double, z: Double, w: Double) {
                dots[dot * 4] = x.toFloat()
                dots[dot * 4 + 1] = y.toFloat()
                dots[dot * 4 + 2] = z.toFloat()
                dots[dot * 4 + 3] = w.toFloat()
            }
            fun ink(dot: Int, which: Int, paint: Paint?, unsaid: Tone.Part, last: Double) {
                Colour.density(told?.get(which) ?: tone(a, paint, unsaid, flat?.depth ?: IN_THE_SKY).let { a.said(keys[i][which])?.over(it) ?: it }, dots, dot * 4)
                dots[dot * 4 + 3] = last.toFloat()
            }
            fun moved(i: Int) = sky.box[i] + at[i] + (flat?.slide?.get(i) ?: 0.0) * slide + (k.tall?.get(i) ?: 0.0) * (1 - slide)
            put(0, moved(0) + k.drift * step, moved(1), 1 / k.size, strength)
            put(1, sky.u.toDouble(), sky.v.toDouble(), sky.box[2] - sky.box[0], sky.box[3] - sky.box[1])
            put(2, sky.dots, over.toDouble(), 2 * sky.reach * k.size * 1.0039, (sky.run or (if (k.prints) 16 else 0) or (if (sky.cut) 32 else 0) or PLAIN[k.plain]).toDouble())
            k.bank?.let { put(3, gone, if (it.fromRight) -1.0 else 1.0, it.rise, it.soft) }
            ink(4, 0, k.body, Tone.Part.cl, k.tear?.let { wayAt(it, v, hold = true)!![0] } ?: WHOLE)
            ink(5, 1, k.shade, Tone.Part.cs, k.shadeLoad)
            ink(6, 2, k.edge, Tone.Part.line, k.edgeStrength)
            // No wider than the plane knows the way to the edge.
            put(7, max(-sky.reach * k.size / 1.7, min(sky.reach * k.size * .95, k.edgeWidth)), i * 19.0 + 7, if (k.edgeFades) 1.0 else 0.0, 0.0)
            out += CloudNow(i, over, dots)
        }
        return out
    }

    private fun tone(a: Light, paint: Paint?, unsaid: Tone.Part, depth: Double): DoubleArray {
        paint?.colour?.let { return a.on(it, a.said("cloud"), depth) }
        return a.tone.colour(
            when (paint?.part) {
                null -> unsaid
                Paint.Part.Lamp -> return LAMP
                Paint.Part.Cl -> Tone.Part.cl
                Paint.Part.Cs -> Tone.Part.cs
                Paint.Part.Line -> Tone.Part.line
                Paint.Part.Snow -> Tone.Part.snow
            },
        )
    }

    /** The colours that a cloud has on its way; null where the light says it. Halfway to such a one the light says it already. */
    private fun inksAt(inks: List<CloudInks>, v: Double): List<DoubleArray?> {
        if (v <= inks.first().at) return inks.first().colours
        if (v >= inks.last().at) return inks.last().colours
        var i = 0
        while (v >= inks[i + 1].at) i++
        val a = inks[i]
        val b = inks[i + 1]
        val t = (v - a.at) / (b.at - a.at)
        return List(a.colours.size) { j -> a.colours[j]?.let { c -> if (b.leftOut[j]) c else b.colours[j]?.let { Colour.mix(c, it, t) } } }
    }

    /** The one that divides two weathers, if it passes now, and then those of light. */
    fun fronts(a: Light, slide: Double = 1.0): List<FrontNow> {
        if (story.fronts.isEmpty()) return emptyList()
        val out = ArrayList<FrontNow>()
        for ((i, f) in story.fronts.withIndex()) {
            if (f.cast != null) {
                burns(a, f).takeIf { it >= .01 }?.let { out += FrontNow(i, f, castDots(f, it) ?: return@let) }
                continue
            }
            if (f.at != null) {
                if (a.sides.isEmpty() || a.air.front !== f) continue
                out.add(0, FrontNow(i, f, frontDots(f, i, wayAt(f.line, a.hour, hold = true)!!, 1.0), f.rim?.let { Colour.density(it.colour) + it.width.toFloat() }))
                continue
            }
            val line = wayAt(f.line, way(a, f.cue) ?: continue, hold = false) ?: continue
            // Where the land goes with the page, the line goes with the first flat it changes.
            if (numbers.city.moves) numbers.flats.find { it.name == f.on.firstOrNull() }?.slide?.let { d -> for (k in line.indices) line[k] += d[k % 2] * slide }
            val strength = f.strength * if (f.sky) (1 - a.air.lid) * (1 - a.air.fog) * (1 - a.air.smoke) else 1.0
            if (strength >= .01) out += FrontNow(i, f, frontDots(f, i, line, strength))
        }
        return if (out.size > PressFrame.FRONTS) out.subList(0, PressFrame.FRONTS) else out
    }

    /** How strongly the lamp of a room burns: in its hours of the story, or as a window does, or with the lamps of the house. */
    private fun burns(a: Light, f: FrontFacts): Double {
        val told = a.story != null
        if (f.cue.story != null && f.cue.story != told) return 0.0
        return f.strength * when {
            f.hours != null -> if (told) wayAt(f.hours, a.hour, hold = false)?.get(0) ?: 0.0 else 0.0
            f.pane != null -> windows.of(f.pane, a)?.on ?: 0.0
            else -> a.house
        }
    }

    /** Such a front has no line: its third dot says which ink is drawn where the light falls, and that it is one. Null: there is no such ink. */
    private fun castDots(f: FrontFacts, strength: Double): FloatArray? {
        val ink = numbers.inks.indexOfFirst { it.manner == Manner.Cast && it.key.substringAfterLast('.') == f.cast }
        return if (ink < 0) null else FloatArray(PaletteDots.FRONT * 4).also { it[3] = strength.toFloat(); it[10] = ink + 1f; it[11] = 1f }
    }

    private companion object {
        /** Manner of a cloud that is `plain`. */
        val PLAIN = intArrayOf(0, 64, 192)
        val INKS = listOf("body", "shade", "edge")
        val WHERE_DRAWN = doubleArrayOf(0.0, 0.0, 1.0)
        val LAMP = Colour.lab("#f0b95e")
        /** Depth of a cloud that lies over no flat. */
        const val IN_THE_SKY = .35
        /** Of a cloud that is not torn. */
        const val WHOLE = -2.0
    }
}

/** The numbers at [v] of a way whose rows begin with where they are, straight from one to the next. Before its beginning and after its end it is null, or stays if it is to [hold]. */
internal fun wayAt(way: List<DoubleArray>, v: Double, hold: Boolean): DoubleArray? {
    val first = way.first()
    val last = way.last()
    if (v <= first[0]) return if (v < first[0] && !hold) null else first.copyOfRange(1, first.size)
    if (v >= last[0]) return if (v > last[0] && !hold) null else last.copyOfRange(1, last.size)
    var i = 0
    while (v >= way[i + 1][0]) i++
    val a = way[i]
    val b = way[i + 1]
    val t = (v - a[0]) / (b[0] - a[0])
    return DoubleArray(a.size - 1) { mix(a[it + 1], b[it + 1], t) }
}

/** Three dots of the palette for front [place] of the story, whose line lies at x0, y0, x1, y1 now: normal, offset, strength | wave, tear, soft | seed, soft on land. */
internal fun frontDots(f: FrontFacts, place: Int, line: DoubleArray, strength: Double): FloatArray {
    val (x0, y0, x1, y1) = line
    val n = hypot(x1 - x0, y1 - y0).let { if (it == 0.0) 1.0 else it }
    var nx = -(y1 - y0) / n
    var ny = (x1 - x0) / n
    val new = when (f.side) {
        FrontFacts.Side.Below -> ny
        FrontFacts.Side.Above -> -ny
        FrontFacts.Side.Right -> nx
        FrontFacts.Side.Left -> -nx
    }
    if (new < 0) {
        nx = -nx
        ny = -ny
    }
    return doubleArrayOf(
        nx, ny, nx * x0 + ny * y0, strength, f.waveHeight, 1 / f.waveLength, f.tear, f.soft,
        ((f.seed ?: place) * 31L + 140) % 400.0, f.land ?: if (f.at != null) 70.0 else 0.0, 0.0, 0.0,
    ).let { v -> FloatArray(v.size) { v[it].toFloat() } }
}

/**
 * Which window is the nearest one: two dots a unit of the whole sheet, 0 for none within three units, else the number of the window. The windows
 * move with their flats, so there is one for each [slide] of the camera. It is made row by row, so it takes no more memory than it holds in the end, a byte a dot.
 */
internal fun paneMap(city: PressCity, slide: Float): Grey {
    val w = ceil(city.width * 2).toInt()
    val h = ceil(city.height * 2).toInt()
    val out = ByteArray(w * h)
    val boxes = city.panes.map { p ->
        val dx = p.slideX * slide - city.left
        val dy = p.slideY * slide - city.top
        doubleArrayOf((p.box[0] + dx) * 2, (p.box[1] + dy) * 2, (p.box[2] + dx) * 2, (p.box[3] + dy) * 2)
    }
    val far = FloatArray(w)
    for (y in 0 until h) {
        far.fill(NEVER)
        boxes.forEachIndexed { i, (left, top, right, bottom) ->
            if (y < floor(top - NEAR) || y >= bottom + NEAR) return@forEachIndexed
            val above = max(max(top - y - .5, y + .5 - bottom), 0.0)
            for (x in max(0, floor(left - NEAR).toInt()) until min(w, ceil(right + NEAR).toInt())) {
                // Of two that are equally near the kit takes the later one, but it asks the whole number against a kept one of 24 bits. So it is done here.
                val d = hypot(max(max(left - x - .5, x + .5 - right), 0.0), above)
                if (d <= far[x]) {
                    far[x] = d.toFloat()
                    out[y * w + x] = (i + 1).toByte()
                }
            }
        }
    }
    return Grey(w, h, out)
}

/** All clouds of the city on one sheet, four bytes a dot: how far it is to the edge, load of the body, load of the second ink. What the pack cannot give stays empty. */
internal fun cloudSheet(city: PressCity, planes: PressPlanes): ByteBuffer {
    val out = PressChip.direct(city.cloudWidth * city.cloudHeight * 4)
    city.clouds.forEachIndexed { i, cloud ->
        val block = planes.cloud(i) ?: return@forEachIndexed
        listOf(PlaneName.A0, PlaneName.A1, PlaneName.A2).forEachIndexed { k, name ->
            val p = block[name] ?: return@forEachIndexed
            for (y in 0 until p.height) for (x in 0 until p.width) out.put(((cloud.v + p.y + y) * city.cloudWidth + cloud.u + p.x + x) * 4 + k, p.bytes[y * p.width + x])
        }
    }
    return out
}

/** Dots within which a place belongs to a window, and further than any. */
private const val NEAR = 6.0
private const val NEVER = 9f
