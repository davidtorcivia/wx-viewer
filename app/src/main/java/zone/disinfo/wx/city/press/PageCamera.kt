package zone.disinfo.wx.city.press

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What the camera knows of a city: `scene` of the kit. */
internal class CameraScene(
    val master: DoubleArray, val pageWidth: Double, val pan: Double, val wide: Double?, val widePan: Double?, val lintel: Double?, val least: Double?,
    val number: NumberFacts, val slides: List<Double>,
    /** How far each flat moves, by name. */
    val flats: Map<String, DoubleArray>,
    val boxes: List<CameraBox>,
) {
    companion object {
        /**
         * With the boxes in which people stand in any of these [hours]. They are looked for every six minutes. A new forecast that brings other people
         * lays the picture anew only at the next opening, see [CityAim]; the hour never does, and neither does a day that is kept: its people stand where the page has room for them.
         */
        fun of(numbers: CityNumbers, hours: Hours, company: Company = Company.Weather, last: Double = 47.0): CameraScene {
            val cast = CityCast(numbers)
            val lives = LinkedHashMap<Int, DoubleArray>()
            var h = 0.0
            while (h <= last + .001) {
                for (a in cast.at(hours, h, company, asUsual = true)) {
                    if (a.plant || a.soft) continue
                    val b = cast.box(a)
                    if (b[2] < 4 || b[0] > OLD_WIDTH - 4) continue
                    val q = lives.getOrPut(a.flat - 1) { doubleArrayOf(1e9, 1e9, -1e9, -1e9) }
                    for (i in 0..3) q[i] = if (i < 2) min(q[i], b[i]) else max(q[i], b[i])
                }
                h += .1
            }
            fun tenth(v: Double) = BigDecimal(v).setScale(1, RoundingMode.HALF_UP).toDouble()
            val f = numbers.city
            return CameraScene(
                f.master, f.page[2], f.pan, f.wide, f.widePan, f.lintel, f.least, f.number, f.slides, numbers.flats.associate { it.name to it.slide },
                f.boxes + lives.filterKeys { i -> f.boxes.none { it.name == "people on ${numbers.flats[i].name}" } }.map { (i, b) ->
                    val name = numbers.flats[i].name
                    CameraBox("people on $name", "life", name, doubleArrayOf(tenth(max(0.0, b[0])), tenth(b[1]), tenth(min(OLD_WIDTH, b[2])), tenth(b[3])))
                },
            )
        }

        private const val OLD_WIDTH = 412.0
    }
}

/**
 * Where the drawing lies on the glass: `camera` of the kit, line by line. A point X, Y of a flat is seen at (X + slide - x0) * scale. Rules, dearest
 * first: life above the foot and below the words; the number on nobody; heroes under the words; the number large; the
 * scale near the approved sheet; the flats at rest.
 */
internal object PageCamera {
    /** [left] and [top] in dp, [size] 1 for the full height asked for. */
    class NumberAt(val left: Double, val top: Double, val size: Double)

    /** Something that could not be kept clear, of what, and by how many dp. */
    data class Lost(val what: String, val under: String, val by: Long)

    class Look(val scale: Double, val x0: Double, val y0: Double, val slide: Double, val number: NumberAt?, val lost: List<Lost>, val cost: Double)

    private const val SMALLEST = .74
    private const val GAP = 8.0
    private const val SIDE = 26.0
    private const val STEPS = 26
    private val SIZES = doubleArrayOf(1.0, .92, .84, .76, .68, .6)
    private val COST = mapOf("frame" to .45, "life" to 1000.0, "post" to 1000.0, "soft-life" to 6.0, "hero" to 20.0, "soft" to 1.2)

    /**
     * [width] x [height] of the picture's window in dp; [words] the lower edge of the words in it and [names] that of the names of places, 0 if they stand elsewhere; [numberWidth] and
     * [numberHeight] of the number at full size, 0 if it stands elsewhere; [foot] the upper edge of what covers the bottom. With [stays] the picture lies as it does there, whatever it costs, and so
     * does its number; if that look has none, only the number is hung.
     */
    fun look(width: Double, height: Double, words: Double, names: Double, numberWidth: Double, numberHeight: Double, foot: Double, scene: CameraScene, stays: Look? = null): Look {
        val (mx0, my0, mx1, my1) = scene.master
        val page = scene.pageWidth
        val hasNumber = numberHeight > 0
        val boxes = scene.boxes.filter { it.kind in COST }
        val wide = if (words == 0.0 && !hasNumber) scene.wide else null
        val pan = if (wide != null) scene.widePan ?: scene.pan else scene.pan
        val floor = max(width / (mx1 - mx0), min(scene.least ?: SMALLEST, width / page))
        val ceiling = max(floor, width / (wide ?: page))
        val lintel = if (words != 0.0) scene.lintel else null
        // The names of places stand on the beam and never over its edge, however far down the bar of the phone pushes them.
        val lintelAt = max(names, if (width < 340) 51.5 else if (width < 385) 50.0 else 55 * min(1.2, max(1.0, width / 600)))
        val gap = if (words != 0.0) GAP else 0.0
        /** What a place costs; null if it is no better than [limit]. */
        fun weighed(t: Double, at: List<DoubleArray>, s: Double, x0: Double, y0: Double, limit: Double): Look? {
            var cost = 60 * (ceiling - s) / ceiling + 4 * t + max(0.0, my0 - y0) * .6 + max(0.0, y0 + height / s - my1) * .6 +
                if (lintel != null) abs((lintel - y0) * s - lintelAt) * .8 else 0.0
            val lost = ArrayList<Lost>()
            boxes.forEachIndexed { k, b ->
                val p = at[k]
                val over = words + gap / 2 - (p[1] - y0) * s
                val under = (p[3] - y0) * s - foot
                if (b.kind == "frame") {
                    cost += COST.getValue("frame") * max(0.0, min(p[3], y0) - p[1])
                    return@forEachIndexed
                }
                if (b.kind == "soft" || b.kind == "post") return@forEachIndexed
                if (over > .5) {
                    cost += (if (words != 0.0 || b.kind == "life") COST.getValue(b.kind) else 3.0) * over / 10
                    lost += Lost(b.name, if (words != 0.0) "words" else "top edge", whole(over))
                }
                if (b.kind != "hero" && under > .5) {
                    cost += COST.getValue(b.kind) * under / 10
                    lost += Lost(b.name, "foot", whole(under))
                }
            }
            if (cost >= limit) return null
            val number = if (hasNumber) number(width, words, numberWidth, numberHeight, foot, scene, boxes, at, s, x0, y0, stays?.number) else null
            if (number != null) {
                cost += number.cost
                lost += number.hit
            }
            return Look(s, x0, y0, t, number?.at, lost, cost)
        }
        fun moved(t: Double) = boxes.map { b ->
            val f = scene.flats[b.flat] ?: ZERO
            doubleArrayOf(b.box[0] + f[0] * t, b.box[1] + f[1] * t, b.box[2] + f[0] * t, b.box[3] + f[1] * t)
        }
        if (stays != null) return checkNotNull(stays.run { weighed(slide, moved(slide), scale, x0, y0, Double.POSITIVE_INFINITY) })
        var best: Look? = null
        for (t in scene.slides) {
            val at = moved(t)
            for (i in 0..STEPS) {
                val s = ceiling - (ceiling - floor) * i / STEPS
                val shown = width / s
                // Height: as the sheet hangs, unless the foot asks to lift it or the words to lower it.
                var need = -1e9
                var high = 1e9
                boxes.forEachIndexed { k, b ->
                    if (b.kind == "life") need = max(need, at[k][3] + (GAP - foot) / s)
                    if (b.kind == "life" || b.kind == "hero") high = min(high, at[k][1] - (words + gap) / s)
                }
                val y0 = max(need, min(if (lintel != null) lintel - lintelAt / s else 0.0, high))
                val x0 = max(mx0, min(mx1 - shown, -(shown - page) * pan))
                val found = weighed(t, at, s, x0, y0, best?.cost ?: Double.POSITIVE_INFINITY) ?: continue
                if (best == null || found.cost < best.cost - 1e-9) best = found
            }
        }
        return best!!
    }

    private class Hung(val cost: Double, val at: NumberAt, val hit: List<Lost>)

    /** At the right as on the approved sheet, or else under the words at the left; never anywhere between. */
    private fun number(width: Double, words: Double, fullWidth: Double, fullHeight: Double, foot: Double, scene: CameraScene, boxes: List<CameraBox>, at: List<DoubleArray>, s: Double, x0: Double, y0: Double, /** It is not looked for. */ stays: NumberAt?): Hung? {
        val old = (scene.number.bottom - y0) * s
        // By itself it keeps as far from the upper edge as from the side.
        val top = if (words == 0.0) SIDE else words + GAP + 4
        val right = min(width - SIDE, (scene.number.right - x0) * s + if (scene.number.right < 380) 0.0 else 1e9)
        fun hung(k: Double, x: Double, y: Double, left: Boolean): Hung {
            val w = fullWidth * k
            val h = fullHeight * k
            var cost = (1 - k) * 70 + (if (left) 3 else 0) + abs(old - y - h) * .03
            val hit = ArrayList<Lost>()
            boxes.forEachIndexed { m, b ->
                if (b.kind == "frame") return@forEachIndexed
                val p = at[m]
                val price = COST.getValue(b.kind)
                val ox = min(x + w, (p[2] - x0) * s) - max(x, (p[0] - x0) * s)
                val oy = min(y + h, (p[3] - y0) * s) - max(y, (p[1] - y0) * s) + (if (price > 900) 4 else 0) + b.gap
                if (ox > 0 && oy > 0) {
                    cost += (b.cost?.takeIf { it != 0.0 } ?: price) * min(oy, h) / 10
                    hit += Lost(b.name, "number", whole(oy))
                }
            }
            return Hung(cost, NumberAt(x, y, k), hit)
        }
        if (stays != null) return stays.run { hung(size, left, this.top, left == SIDE) }
        var best: Hung? = null
        for (k in SIZES) {
            val w = fullWidth * k
            val h = fullHeight * k
            if (best != null && best.cost < (1 - k) * 70) break
            for (q in 0 until 14) {
                val y = top + q * 10
                if (q > 0 && (y + h > old + 5 || y + h > foot - 24)) break
                for (left in booleanArrayOf(false, true)) {
                    if (scene.number.side == "right" && left || scene.number.side == "left" && !left) continue
                    val it = hung(k, if (left) SIDE else right - w, y, left)
                    if (best == null || it.cost < best.cost) best = it
                }
            }
        }
        return best
    }

    private val ZERO = DoubleArray(2)
}

/**
 * A window with what the app has measured in it, all in dp. [words] is the lower edge of the words over the picture at the hour that has most of them,
 * [names] the lower edge of the names of places; both 0 where the words stand beside the picture. [foot] is the upper edge of what covers the
 * bottom (strip of hours). [numberWidth] is the width of the widest number of all hours, in shares of its height, so that the picture stands
 * still in a swipe; [numberHeight] how high it would like to be, 0 where it stands beside the picture.
 */
internal class PressWindow(val width: Double, val height: Double, /** Printed dots a dp. */ val dots: Double, val words: Double, val names: Double, val foot: Double, val numberWidth: Double, val numberHeight: Double)

/** The picture and what belongs over it. */
internal class Placed(
    val page: PressPage,
    val look: PageCamera.Look,
    /** Where the number hangs, in dp; null if it is not over the picture. It ends at [numberRight], or begins at [numberLeft] if that is null. */
    val numberLeft: Double?,
    val numberRight: Double?,
    val numberTop: Double?,
    val numberHeight: Double?,
    /** Words over the picture have room from the upper edge down to here, in dp, before they cover a person or what the city is known by. */
    val wordsRoom: Double,
)

/** From a measured window to a [PressPage]: `placeByCamera` and `aim` of the kit's page. */
internal object PageLayout {
    /** Words beside the picture: so many dp are theirs, the rest is the window of the picture; 0 on an upright page. */
    fun panel(width: Double, height: Double): Double =
        if (width <= height * 1.15) 0.0 else whole(clamp(width * .45, min(PANEL_LEAST, width * .52), 410 * large(width, height))).toDouble()

    /** How high the number would like to be on a page of this size. */
    fun numberHeight(facts: CityFacts, width: Double, height: Double): Double = numberHeight(facts.number.height, width, height)

    fun numberHeight(number: Double, width: Double, height: Double): Double = number * large(width, height)

    private fun large(width: Double, height: Double) = clamp(min(width, height) / 640, 1.0, 1.25)

    fun place(w: PressWindow, scene: CameraScene, /** See [PageCamera.look]. */ stays: PageCamera.Look? = null): Placed {
        require(w.width > 0 && w.height > 0 && w.dots > 0) { "no window" }
        val over = w.words > 0
        val look = PageCamera.look(w.width, w.height, w.words, if (over) w.names else 0.0, w.numberWidth * w.numberHeight, w.numberHeight, if (over) w.foot else w.height, scene, stays)
        val s = look.scale
        val x0 = look.x0
        val y0 = look.y0
        val width = max(1, whole(w.width * w.dots).toInt())
        val lay = PressLay(width, max(1, whole(w.height * w.dots).toInt()), x0.toFloat(), y0.toFloat(), (width / (w.width / s)).toFloat(), look.slide.toFloat())
        val n = look.number
        val nw = w.numberWidth * w.numberHeight * (n?.size ?: 0.0)
        val nh = w.numberHeight * (n?.size ?: 0.0)
        fun box(l: Double, t: Double, r: Double, b: Double) = floatArrayOf(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        val names = y0 + (if (over) w.names else NO_NAMES) / s
        return Placed(
            PressPage(
                lay,
                if (over) box(x0 - 60, y0 - 60, x0 + w.width / s + 60, w.words / s + y0) else null,
                if (over && n != null) box(n.left / s + x0 - 6, n.top / s + y0 - 6, (n.left + nw) / s + x0 + 6, (n.top + nh) / s + y0 + 6) else null,
                if (over) floatArrayOf((w.foot / s + y0).toFloat(), ((w.foot + 46) / s + y0).toFloat()) else null,
                floatArrayOf((names - 12).toFloat(), (names + if (scene.lintel != null) 40 else 30).toFloat()), w.width,
            ),
            look, n?.left, n?.let { if (it.left < 27) null else it.left + nw }, n?.top, n?.let { nh },
            scene.boxes.filter { it.kind == "life" || it.kind == "hero" }.minOfOrNull { b -> (b.box[1] + (scene.flats[b.flat]?.get(1) ?: 0.0) * look.slide - y0) * s }?.coerceIn(0.0, max(0.0, w.foot)) ?: max(0.0, w.foot),
        )
    }

    private const val PANEL_LEAST = 372.0
    private const val NO_NAMES = 40.0
}
