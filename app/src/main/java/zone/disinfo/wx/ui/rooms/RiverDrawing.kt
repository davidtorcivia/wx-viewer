package zone.disinfo.wx.ui.rooms

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.roundToInt
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.ui.city.PAPER
import zone.disinfo.wx.ui.city.Wash
import zone.disinfo.wx.ui.city.WashSheet

/** The hours along a river [width] dp wide: they end before the edge, so that the numbers of the last hour have room. */
internal class RiverAxis(private val width: Float, private val last: Int, letters: Float) {
    private val end = 40 * letters
    private val long = width - 2 * SIDE - end

    fun x(hour: Float) = SIDE + hour * long / last

    fun hour(x: Float) = ((x - SIDE) / long * last).roundToInt().coerceIn(0, last)

    companion object {
        const val SIDE = 26f
    }
}

/** The ink on the paper: of the runs, of the estimate, of words, and of the scale. */
internal class RiverInk(val run: Color, val stroke: Color, val word: Color, val rule: Color) {
    companion object {
        /** The paper left bare in a wash. */
        val estimate = Color(0xfffaf3de)
        private val DAY = RiverInk(Color(0x611f2a3a), Color(0xff1c2230), Color(0xff111a2a), Color(30, 34, 40, 46))
        private val NIGHT = RiverInk(Color(0x59d9e0ea), Color(0xfff6eed6), PAPER, Color(250, 243, 222, 46))

        fun of(isPale: Boolean) = if (isPale) NIGHT else DAY
    }
}

/** A line straight through every value and rounded between them; [flat]: it never swings over them, as a total may not. */
internal fun Path.curve(points: List<Offset>, flat: Boolean, move: Boolean = true) {
    val n = points.size
    if (n == 0) return
    fun slope(i: Int) = (points[i + 1].y - points[i].y) / (points[i + 1].x - points[i].x)
    fun way(i: Int): Float {
        val a = if (i > 0) slope(i - 1) else return slope(0)
        val b = if (i < n - 1) slope(i) else return a
        return if (!flat) (a + b) / 2 else if (a * b <= 0) 0f else 2 * a * b / (a + b)
    }
    if (move) moveTo(points[0].x, points[0].y) else lineTo(points[0].x, points[0].y)
    for (i in 1 until n) {
        val d = (points[i].x - points[i - 1].x) / 3
        cubicTo(points[i - 1].x + d, points[i - 1].y + way(i - 1) * d, points[i].x - d, points[i].y - way(i) * d, points[i].x, points[i].y)
    }
}

/** Where on the page the values and hours of a river stand, in pixels. */
internal class RiverPlace(river: River, size: Size, marks: Float, letters: Float, density: Float) {
    private val axis = RiverAxis(size.width / density, river.last, letters)
    private val scale = density
    private val top = 34 * letters * density
    private val foot = size.height - marks - 14 * density
    private val from = river.floor
    private val high = river.top - river.floor
    fun x(hour: Float) = axis.x(hour) * scale
    fun y(value: Double) = foot - ((value - from) / high).toFloat() * (foot - top)
    fun value(y: Float): Double = from + (foot - y) / (foot - top) * high
    fun line(hours: List<Pair<Float, Double>>) = hours.map { (h, v) -> Offset(x(h), y(v)) }
}

/**
 * Where the numbers of a read hour stand, beside the two cuts that end its range: the upper one over its cut and the lower one under it, on the right
 * of the line at [x], or on its left where there is water on the right or the page ends. In a deep trough or under a steep crest both sides are water:
 * there it stands in the line itself, which leaves it room. All in pixels, [dp] of them to one dp.
 */
internal object RiverRange {
    /** dp from the line: past the cut, which reaches 5. */
    private const val ASIDE = 9f
    /** dp from the estimate to a cut that is seen as one of its own. */
    const val LEAST = 9f

    fun upper(x: Float, y: Float, words: Size, dp: Float, end: Float, bank: (Float) -> Float): Rect =
        place(x, y - words.height * .5f - 5 * dp, words, dp, end) { box -> reach(box).maxOf { box.bottom - bank(it) } }

    fun lower(x: Float, y: Float, words: Size, dp: Float, end: Float, foot: Float, bank: (Float) -> Float): Rect =
        place(x, minOf(y + words.height * .5f + 5 * dp, foot - words.height * .5f - dp), words, dp, end) { box -> reach(box).maxOf { bank(it) - box.top } }

    private fun reach(box: Rect) = List(5) { box.left + box.width * it / 4 }

    /** [wet]: how deep a box stands in the water. */
    private fun place(x: Float, middle: Float, words: Size, dp: Float, end: Float, wet: (Rect) -> Float): Rect {
        val top = middle - words.height / 2
        val right = Rect(Offset(x + ASIDE * dp, top), words)
        val left = Rect(Offset(x - ASIDE * dp - words.width, top), words)
        if (right.right > end) return left
        if (left.left < 4 * dp) return right
        val there = wet(right)
        val here = wet(left)
        val middle = Rect(Offset(x - words.width / 2, top), words)
        return if (minOf(there, here) > 3 * dp && wet(middle) < minOf(there, here)) middle else if (there > 0 && here < there) left else right
    }
}

/** [river] with its scale, the numbers of its last hour, the hours under it, and the hour that is [read]. */
internal fun DrawScope.river(river: River, ink: RiverInk, units: DisplayUnits, read: Int?, marks: Float, /** Of the height of the [marks] this belongs to the bar of the system. */ low: Float, letters: Float, measurer: TextMeasurer, label: TextStyle, strong: TextStyle, under: List<Triple<Int, String, String>>, sheet: WashSheet, /** The strongest hour in words. */ peakWord: String?) {
    val at = RiverPlace(river, size, marks, letters, density)
    val flat = river.subject.falls
    val dp = density
    val end = at.x(river.last.toFloat())
    fun put(text: String, style: TextStyle, x: Float, middle: Float, align: Float, colour: Color = ink.word) {
        val laid = measurer.measure(text, style.copy(color = colour), softWrap = false, maxLines = 1)
        drawText(laid, topLeft = Offset((x - align * laid.size.width).coerceIn(4 * dp, (size.width - laid.size.width - 4 * dp).coerceAtLeast(4 * dp)), middle - laid.size.height / 2f))
    }
    val right = river.subject == Subject.Wind
    val estimate = at.line(river.hours.map { it.hour to it.value })
    // How warm, wet or windy it may be at the hour that is read, at either end; a number that says the same as the large one is left out, and one whose cut lies under the ring.
    val range = read?.let { h -> river.at(h.toFloat()) }?.let { now ->
        val x = at.x(read.toFloat())
        fun words(value: Double) = (river.subject.figures(value, units) + if (river.subject == Subject.Temperature) "°" else "")
            .takeIf { river.subject.figures(value, units) != river.subject.figures(now.value, units) && abs(at.y(value) - at.y(now.value)) >= RiverRange.LEAST * dp }
            ?.let { measurer.measure(it, label.copy(color = ink.word), softWrap = false, maxLines = 1) }
        val high = at.line(river.hours.map { it.hour to it.high })
        val low = at.line(river.hours.map { it.hour to it.low })
        listOfNotNull(
            words(now.high)?.let { it to RiverRange.upper(x, at.y(now.high), Size(it.size.width.toFloat(), it.size.height.toFloat()), dp, end + 4 * dp) { px -> heightAt(high, px, flat) } },
            words(now.low)?.let { it to RiverRange.lower(x, at.y(now.low), Size(it.size.width.toFloat(), it.size.height.toFloat()), dp, end + 4 * dp, size.height - marks) { px -> heightAt(low, px, flat) } },
        )
    }.orEmpty()
    // The scale: thin cuts in the land with one number each, but none where the estimate runs.
    // A total is a wash: it stands on one line and tells its range at its end.
    for (tick in river.ticks) {
        if (flat && tick != 0.0) continue
        val y = at.y(tick)
        drawRect(ink.rule, Offset(0f, y - .4f * dp), Size(end, .8f * dp))
        val from = if (right) end - 56 * dp else at.x(0f) - 4 * dp
        // Nor does its number where the water is.
        val number = y - 20 * dp..y + 2 * dp
        val isFree = river.hours.none { at.x(it.hour) in from - 6 * dp..from + 44 * dp && at.y(it.high) < number.endInclusive && at.y(it.low) > number.start }
        // Nor under those of the hour that is read.
        val isTaken = range.any { (_, box) -> box.top < number.endInclusive && box.bottom > number.start && box.left < from + 60 * dp && box.right > from - 6 * dp }
        if (tick != 0.0 && isFree && !isTaken) put(tickWord(river, tick, units), label, if (right) end - 7 * dp else at.x(0f), y - 9 * letters * dp, if (right) 1f else 0f)
    }
    if (!river.isDry) clipRect(right = end + 6 * dp) { if (flat) total(river, at, ink, estimate, sheet) else water(river, at, ink, units, estimate, sheet) }
    // The last hour, each number at its own height; where they would touch only the estimate is said.
    river.at(river.last.toFloat())?.let { last ->
        val three = listOf(last.high to false, last.value to true, last.low to false).filter { it.second || river.subject.figures(it.first, units) != river.subject.figures(last.value, units) }
        val apart = three.zipWithNext().all { (a, b) -> at.y(b.first) - at.y(a.first) >= 18 * letters * dp }
        for ((value, isEstimate) in if (apart) three else three.filter { it.second }) {
            val y = at.y(value)
            put(river.subject.figures(value, units) + if (river.subject == Subject.Temperature) "°" else "", if (isEstimate) strong else label, end + 10 * dp, y, 0f)
        }
    }
    if (read == null && peakWord != null) river.peak?.let { peak ->
        val x = at.x(peak.hour)
        val over = river.runs.flatten().filter { abs(at.x(it.first) - x) < 50 * dp }.maxOfOrNull { it.second } ?: peak.high
        put(peakWord, label, x, at.y(maxOf(over, peak.high)) - 14 * letters * dp, .5f)
    }
    val foot = size.height - marks
    cut(ink.word, foot)
    val broadly = marks - low
    var free = 0f
    for ((h, word, value) in under) {
        val broad = maxOf(measurer.measure(word, label, softWrap = false).size.width, measurer.measure(value, strong, softWrap = false).size.width)
        val left = at.x(h.toFloat()) - if (h == 0) 0f else broad / 2f
        if (left < free || left + broad > size.width) continue
        free = left + broad + 10 * dp
        val align = if (h == 0) 0f else .5f
        put(word, label, at.x(h.toFloat()), foot + broadly * .3f, align)
        put(value, strong, at.x(h.toFloat()), foot + broadly * .72f, align)
    }
    if (read != null) river.at(read.toFloat())?.let { now ->
        val x = at.x(read.toFloat())
        // The line leaves out a number that stands in it.
        fun line(from: Float, to: Float) {
            val gap = range.firstOrNull { (_, box) -> x in box.left..box.right && box.center.y in from..to }?.second ?: return drawLine(ink.word, Offset(x, from), Offset(x, to), 1.2f * dp)
            if (gap.top > from) drawLine(ink.word, Offset(x, from), Offset(x, gap.top), 1.2f * dp)
            if (gap.bottom < to) drawLine(ink.word, Offset(x, gap.bottom), Offset(x, to), 1.2f * dp)
        }
        line(0f, at.y(now.high))
        drawLine(RiverInk.estimate, Offset(x, at.y(now.high)), Offset(x, at.y(now.low)), 1.2f * dp)
        line(at.y(now.low), foot)
        for (y in listOf(at.y(now.high), at.y(now.low))) drawLine(ink.word, Offset(x - 5 * dp, y), Offset(x + 5 * dp, y), 1.6f * dp)
        for ((words, box) in range) drawText(words, topLeft = box.topLeft)
        drawCircle(RiverInk.estimate, 5.4f * dp, Offset(x, at.y(now.value)))
        drawCircle(RiverInk.of(false).stroke, 5.4f * dp, Offset(x, at.y(now.value)), style = Stroke(1.6f * dp))
    }
}

private fun tickWord(river: River, tick: Double, units: DisplayUnits): String {
    val text = if (tick == Math.rint(tick)) tick.toLong().toString() else tick.toBigDecimal().setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    return text + if (river.subject == Subject.Temperature) "°" else if (tick == river.ticks.last()) " ${river.subject.unit(units)}" else ""
}

/** How high the [curve] through [points] runs at [x]. */
internal fun heightAt(points: List<Offset>, x: Float, flat: Boolean = true): Float {
    val i = points.indexOfLast { it.x <= x }
    if (i < 0) return points.first().y
    if (i >= points.lastIndex) return points.last().y
    fun slope(k: Int) = (points[k + 1].y - points[k].y) / (points[k + 1].x - points[k].x)
    fun way(k: Int): Float {
        val a = if (k > 0) slope(k - 1) else return slope(0)
        val b = if (k < points.lastIndex) slope(k) else return a
        return if (!flat) (a + b) / 2 else if (a * b <= 0) 0f else 2 * a * b / (a + b)
    }
    val (a, b) = points[i] to points[i + 1]
    val d = b.x - a.x
    val t = (x - a.x) / d
    val u = 1 - t
    return u * u * u * a.y + 3 * u * u * t * (a.y + way(i) * d / 3) + 3 * u * t * t * (b.y - way(i + 1) * d / 3) + t * t * t * b.y
}

/** A total in watercolour, rain green and snow blue, from where it begins to fall, with the pale line of the estimate through it. */
private fun DrawScope.total(river: River, at: RiverPlace, ink: RiverInk, estimate: List<Offset>, sheet: WashSheet) {
    val dp = density
    val high = at.line(river.hours.map { it.hour to it.high })
    val low = at.line(river.hours.map { it.hour to it.low })
    val zero = at.y(0.0)
    val top = high.minOf { it.y } - AIR * dp
    val place = Rect(high.first().x, top, high.last().x, zero + AIR * dp)
    val isNight = ink.word == PAPER
    with(sheet) {
        lay(river to isNight, place) { width, height ->
            Wash.range(width, height, if (river.subject == Subject.Snow) Wash.Pigment.Snow else Wash.Pigment.Rain, isNight) { x ->
                val px = place.left + x * dp / Wash.STEP
                val upper = heightAt(high, px)
                if (zero - upper < .6f * dp) null else {
                    val middle = heightAt(estimate, px)
                    Wash.Column((minOf(upper, middle - 1.6f * dp) - top) / dp * Wash.STEP, (maxOf(heightAt(low, px), middle + 1.6f * dp) - top) / dp * Wash.STEP, (middle - top) / dp * Wash.STEP)
                }
            }
        }
    }
    val from = high.indexOfFirst { zero - it.y >= .6f * dp }.coerceAtLeast(1) - 1
    drawPath(Path().apply { curve(estimate.drop(from), flat = true) }, ink.stroke, style = Stroke(2.4f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** So much paper is around a wash, in dp, for the unevenness of its shores. */
private const val AIR = 6

/** Temperature or wind in watercolour between the banks of eight of ten runs, deepest where the middle half of them lies; over it the runs as hairs of a dry brush, and the estimate in one stroke. */
private fun DrawScope.water(river: River, at: RiverPlace, ink: RiverInk, units: DisplayUnits, estimate: List<Offset>, sheet: WashSheet) {
    val dp = density
    val (high, low) = at.line(river.hours.map { it.hour to it.high }) to at.line(river.hours.map { it.hour to it.low })
    val (deepHigh, deepLow) = at.line(river.hours.map { it.hour to it.channelHigh }) to at.line(river.hours.map { it.hour to it.channelLow })
    val top = high.minOf { it.y } - AIR * 2 * dp
    // It comes from behind the edge of the page, and is brushed out where the forecast ends.
    val place = Rect(0f, top, minOf(estimate.last().x, at.x(river.last.toFloat()) + 6 * dp), low.maxOf { it.y } + AIR * 2 * dp)
    val isNight = ink.word == PAPER
    val isFahrenheit = units.toTemp(32.0) == 32.0
    with(sheet) {
        lay(river to isNight, place) { width, height ->
            val colours: (Int) -> Pair<Int, Int> =
                if (river.subject == Subject.Wind) (if (isNight) Wash.Pigment.Wind.night else Wash.Pigment.Wind.day).let { { _ -> it } }
                else { y -> at.value(top + y * dp / Wash.STEP).let { Wash.warmth((if (isFahrenheit) it else it * 9 / 5 + 32).toFloat(), isNight) } }
            Wash.range(width, height, colours, isNight, tear = .3f) { x ->
                val px = place.left + x * dp / Wash.STEP
                if (px < estimate.first().x) null else {
                    fun up(y: Float) = (y - top) / dp * Wash.STEP
                    val middle = up(heightAt(estimate, px, false))
                    // Where all runs agree the water is still seen.
                    val upper = minOf(up(heightAt(high, px, false)), middle - LEAST)
                    val lower = maxOf(up(heightAt(low, px, false)), middle + LEAST)
                    Wash.Column(upper, lower, middle, minOf(up(heightAt(deepHigh, px, false)), middle - LEAST / 2), maxOf(up(heightAt(deepLow, px, false)), middle + LEAST / 2))
                }
            }
        }
    }
    val hair = Stroke(.9f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (run in river.runs) drawPath(Path().apply { curve(at.line(run), false) }, ink.run, style = hair)
    drawPath(stroke(maxOf(0f, estimate.first().x), minOf(place.right, at.x(river.last.toFloat())), dp) { heightAt(estimate, it, false) }, ink.stroke)
}

/** So many dp the thinnest water is broad on either side of the estimate. */
private const val LEAST = 4f

/** One stroke of a brush along [y], which swells and thins as a hand does it, and is lifted at its end. */
private fun stroke(from: Float, to: Float, dp: Float, y: (Float) -> Float): Path {
    val n = ((to - from) / (3 * dp)).toInt().coerceAtLeast(2)
    val xs = List(n + 1) { from + (to - from) * it / n }
    /** Half as broad as the brush is, straight across its way. */
    fun half(x: Float): Float {
        val along = x / dp
        val lifted = ((to - x) / (30 * dp)).coerceIn(0f, 1f)
        return dp * (1.25f + .38f * sin(along * .043f) + .22f * sin(along * .117f + 1f)) * (.25f + .75f * lifted)
    }
    return Path().apply {
        fun side(i: Int, sign: Int): Offset {
            val a = xs[maxOf(0, i - 1)]
            val b = xs[minOf(n, i + 1)]
            val (dx, dy) = b - a to y(b) - y(a)
            val by = sign * half(xs[i]) / hypot(dx, dy)
            return Offset(xs[i] + dy * by, y(xs[i]) - dx * by)
        }
        for (i in 0..n) side(i, 1).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
        for (i in n downTo 0) side(i, -1).let { lineTo(it.x, it.y) }
        close()
    }
}
