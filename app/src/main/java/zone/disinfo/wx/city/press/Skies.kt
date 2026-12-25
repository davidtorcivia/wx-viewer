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
 * move with their flats, so there is one for each [slide] of the camera.
 */
internal fun paneMap(city: PressCity, slide: Float): Grey {
    val w = ceil(city.width * 2).toInt()
    val h = ceil(city.height * 2).toInt()
    val out = ByteArray(w * h)
    val far = FloatArray(w * h) { NEVER }
    city.panes.forEachIndexed { i, pane ->
        val flat = city.flats[pane.flat - 1]
        val dx = flat.slideX.toDouble() * slide - city.left
        val dy = flat.slideY.toDouble() * slide - city.top
        val left = (pane.box[0] + dx) * 2
        val top = (pane.box[1] + dy) * 2
        val right = (pane.box[2] + dx) * 2
        val bottom = (pane.box[3] + dy) * 2
        for (y in max(0, floor(top - NEAR).toInt()) until min(h, ceil(bottom + NEAR).toInt())) for (x in max(0, floor(left - NEAR).toInt()) until min(w, ceil(right + NEAR).toInt())) {
            val d = hypot(max(max(left - x - .5, x + .5 - right), 0.0), max(max(top - y - .5, y + .5 - bottom), 0.0)).toFloat()
            if (d <= far[y * w + x]) {
                far[y * w + x] = d
                out[y * w + x] = (i + 1).toByte()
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
