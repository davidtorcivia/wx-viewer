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
import androidx.compose.ui.text.TextLayoutResult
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

/** Precomputed static geometry, paths, and laid-out labels for a [River] at one layout size, so 120 fps hour scrubbing allocates no Paths or static TextLayoutResults. */
internal class RiverGeometry(
    val river: River,
    val ink: RiverInk,
    val units: DisplayUnits,
    val size: Size,
    val marks: Float,
    val dp: Float,
    val at: RiverPlace,
    val flat: Boolean,
    val end: Float,
    val foot: Float,
    val estimate: List<Offset>,
    val high: List<Offset>,
    val low: List<Offset>,
    val deepHigh: List<Offset>,
    val deepLow: List<Offset>,
    val washPlace: Rect,
    val runPaths: List<Path>,
    val estimatePath: Path?,
    val ticks: List<TickLine>,
    val lastLabels: List<Pair<TextLayoutResult, Offset>>,
    val peakLabel: Pair<TextLayoutResult, Offset>?,
    val underLabels: List<Pair<TextLayoutResult, Offset>>,
) {
    class TickLine(val y: Float, val from: Float, val word: Pair<TextLayoutResult, Offset>?)

    companion object {
        fun build(
            river: River,
            ink: RiverInk,
            units: DisplayUnits,
            size: Size,
            marks: Float,
            lowInset: Float,
            letters: Float,
            dp: Float,
            measurer: TextMeasurer,
            label: TextStyle,
            strong: TextStyle,
            under: List<Triple<Int, String, String>>,
            peakWord: String?,
        ): RiverGeometry {
            val at = RiverPlace(river, size, marks, letters, dp)
            val flat = river.subject.falls
            val end = at.x(river.last.toFloat())
            val foot = size.height - marks
            val right = river.subject == Subject.Wind
            val labelStyled = label.copy(color = ink.word)
            val strongStyled = strong.copy(color = ink.word)
            fun measureAt(text: String, style: TextStyle, x: Float, middle: Float, align: Float): Pair<TextLayoutResult, Offset> {
                val laid = measurer.measure(text, style, softWrap = false, maxLines = 1)
                val pos = Offset((x - align * laid.size.width).coerceIn(4 * dp, (size.width - laid.size.width - 4 * dp).coerceAtLeast(4 * dp)), middle - laid.size.height / 2f)
                return laid to pos
            }

            val estimate = at.line(river.hours.map { it.hour to it.value })
            val high = at.line(river.hours.map { it.hour to it.high })
            val low = at.line(river.hours.map { it.hour to it.low })
            val deepHigh = if (flat) emptyList() else at.line(river.hours.map { it.hour to it.channelHigh })
            val deepLow = if (flat) emptyList() else at.line(river.hours.map { it.hour to it.channelLow })

            val washPlace: Rect
            val runPaths: List<Path>
            val estimatePath: Path?
            if (river.isDry || estimate.isEmpty()) {
                washPlace = Rect.Zero
                runPaths = emptyList()
                estimatePath = null
            } else if (flat) {
                val zero = at.y(0.0)
                val top = high.minOf { it.y } - AIR * dp
                washPlace = Rect(high.first().x, top, high.last().x, zero + AIR * dp)
                runPaths = emptyList()
                val from = high.indexOfFirst { zero - it.y >= .6f * dp }.coerceAtLeast(1) - 1
                estimatePath = Path().apply { curve(estimate.drop(from), flat = true) }
            } else {
                val top = high.minOf { it.y } - AIR * 2 * dp
                washPlace = Rect(0f, top, minOf(estimate.last().x, end + 6 * dp), low.maxOf { it.y } + AIR * 2 * dp)
                runPaths = river.runs.map { run -> Path().apply { curve(at.line(run), false) } }
                estimatePath = stroke(maxOf(0f, estimate.first().x), minOf(washPlace.right, end), dp) { heightAt(estimate, it, false) }
            }

            val ticks = buildList {
                for (tick in river.ticks) {
                    if (flat && tick != 0.0) continue
                    val y = at.y(tick)
                    val from = if (right) end - 56 * dp else at.x(0f) - 4 * dp
                    val number = y - 20 * dp..y + 2 * dp
                    val isFree = tick != 0.0 && river.hours.none { at.x(it.hour) in from - 6 * dp..from + 44 * dp && at.y(it.high) < number.endInclusive && at.y(it.low) > number.start }
                    val word = if (isFree) measureAt(tickWord(river, tick, units), labelStyled, if (right) end - 7 * dp else at.x(0f), y - 9 * letters * dp, if (right) 1f else 0f) else null
                    add(TickLine(y, from, word))
                }
            }

            val lastLabels = buildList {
                river.at(river.last.toFloat())?.let { last ->
                    val three = listOf(last.high to false, last.value to true, last.low to false).filter { it.second || river.subject.figures(it.first, units) != river.subject.figures(last.value, units) }
                    val apart = three.zipWithNext().all { (a, b) -> at.y(b.first) - at.y(a.first) >= 18 * letters * dp }
                    for ((value, isEstimate) in if (apart) three else three.filter { it.second }) {
                        add(measureAt(river.subject.figures(value, units) + if (river.subject == Subject.Temperature) "°" else "", if (isEstimate) strongStyled else labelStyled, end + 10 * dp, at.y(value), 0f))
                    }
                }
            }

            val peakLabel = peakWord?.let { word ->
                river.peak?.let { peak ->
                    val x = at.x(peak.hour)
                    val over = river.runs.flatten().filter { abs(at.x(it.first) - x) < 50 * dp }.maxOfOrNull { it.second } ?: peak.high
                    measureAt(word, labelStyled, x, at.y(maxOf(over, peak.high)) - 14 * letters * dp, .5f)
                }
            }

            val underLabels = buildList {
                val broadly = marks - lowInset
                var free = 0f
                for ((h, word, value) in under) {
                    val align = if (h == 0) 0f else .5f
                    val x = at.x(h.toFloat())
                    val laidWord = measurer.measure(word, labelStyled, softWrap = false, maxLines = 1)
                    val laidVal = measurer.measure(value, strongStyled, softWrap = false, maxLines = 1)
                    val broad = maxOf(laidWord.size.width, laidVal.size.width)
                    val left = x - if (h == 0) 0f else broad / 2f
                    if (left < free || left + broad > size.width) continue
                    free = left + broad + 10 * dp
                    add(laidWord to Offset((x - align * laidWord.size.width).coerceIn(4 * dp, (size.width - laidWord.size.width - 4 * dp).coerceAtLeast(4 * dp)), foot + broadly * .3f - laidWord.size.height / 2f))
                    add(laidVal to Offset((x - align * laidVal.size.width).coerceIn(4 * dp, (size.width - laidVal.size.width - 4 * dp).coerceAtLeast(4 * dp)), foot + broadly * .72f - laidVal.size.height / 2f))
                }
            }

            return RiverGeometry(
                river, ink, units, size, marks, dp, at, flat, end, foot, estimate, high, low, deepHigh, deepLow,
                washPlace, runPaths, estimatePath, ticks, lastLabels, peakLabel, underLabels,
            )
        }
    }
}

/** Draws a precomputed [RiverGeometry] with the live [read] hour overlay at 120 fps. */
internal fun DrawScope.drawRiver(g: RiverGeometry, read: Int?, measurer: TextMeasurer, label: TextStyle, sheet: WashSheet) {
    val river = g.river
    val at = g.at
    val dp = g.dp
    val end = g.end
    val ink = g.ink
    val units = g.units
    val range = read?.let { h -> river.at(h.toFloat()) }?.let { now ->
        val x = at.x(read.toFloat())
        val labelStyled = label.copy(color = ink.word)
        fun words(value: Double) = (river.subject.figures(value, units) + if (river.subject == Subject.Temperature) "°" else "")
            .takeIf { river.subject.figures(value, units) != river.subject.figures(now.value, units) && abs(at.y(value) - at.y(now.value)) >= RiverRange.LEAST * dp }
            ?.let { measurer.measure(it, labelStyled, softWrap = false, maxLines = 1) }
        listOfNotNull(
            words(now.high)?.let { it to RiverRange.upper(x, at.y(now.high), Size(it.size.width.toFloat(), it.size.height.toFloat()), dp, end + 4 * dp) { px -> heightAt(g.high, px, g.flat) } },
            words(now.low)?.let { it to RiverRange.lower(x, at.y(now.low), Size(it.size.width.toFloat(), it.size.height.toFloat()), dp, end + 4 * dp, g.foot) { px -> heightAt(g.low, px, g.flat) } },
        )
    }.orEmpty()

    for (tick in g.ticks) {
        drawRect(ink.rule, Offset(0f, tick.y - .4f * dp), Size(end, .8f * dp))
        val word = tick.word ?: continue
        val numberStart = tick.y - 20 * dp
        val numberEnd = tick.y + 2 * dp
        val isTaken = range.any { (_, box) -> box.top < numberEnd && box.bottom > numberStart && box.left < tick.from + 60 * dp && box.right > tick.from - 6 * dp }
        if (!isTaken) drawText(word.first, topLeft = word.second)
    }

    if (!river.isDry && g.estimate.isNotEmpty()) clipRect(right = end + 6 * dp) {
        val isNight = ink.word == PAPER
        val place = g.washPlace
        if (g.flat) {
            val zero = at.y(0.0)
            val top = place.top
            with(sheet) {
                lay(river to isNight, place) { width, height ->
                    Wash.range(width, height, if (river.subject == Subject.Snow) Wash.Pigment.Snow else Wash.Pigment.Rain, isNight) { x ->
                        val px = place.left + x * dp / Wash.STEP
                        val upper = heightAt(g.high, px)
                        if (zero - upper < .6f * dp) null else {
                            val middle = heightAt(g.estimate, px)
                            Wash.Column((minOf(upper, middle - 1.6f * dp) - top) / dp * Wash.STEP, (maxOf(heightAt(g.low, px), middle + 1.6f * dp) - top) / dp * Wash.STEP, (middle - top) / dp * Wash.STEP)
                        }
                    }
                }
            }
            g.estimatePath?.let { drawPath(it, ink.stroke, style = Stroke(2.4f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        } else {
            val top = place.top
            val isFahrenheit = units.toTemp(32.0) == 32.0
            with(sheet) {
                lay(river to isNight, place) { width, height ->
                    val colours: (Int) -> Pair<Int, Int> =
                        if (river.subject == Subject.Wind) (if (isNight) Wash.Pigment.Wind.night else Wash.Pigment.Wind.day).let { { _ -> it } }
                        else { y -> at.value(top + y * dp / Wash.STEP).let { Wash.warmth((if (isFahrenheit) it else it * 9 / 5 + 32).toFloat(), isNight) } }
                    Wash.range(width, height, colours, isNight, tear = .3f) { x ->
                        val px = place.left + x * dp / Wash.STEP
                        if (px < g.estimate.first().x) null else {
                            fun up(y: Float) = (y - top) / dp * Wash.STEP
                            val middle = up(heightAt(g.estimate, px, false))
                            val upper = minOf(up(heightAt(g.high, px, false)), middle - LEAST)
                            val lower = maxOf(up(heightAt(g.low, px, false)), middle + LEAST)
                            Wash.Column(upper, lower, middle, minOf(up(heightAt(g.deepHigh, px, false)), middle - LEAST / 2), maxOf(up(heightAt(g.deepLow, px, false)), middle + LEAST / 2))
                        }
                    }
                }
            }
            val hair = Stroke(.9f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round)
            for (path in g.runPaths) drawPath(path, ink.run, style = hair)
            g.estimatePath?.let { drawPath(it, ink.stroke) }
        }
    }

    for ((laid, pos) in g.lastLabels) drawText(laid, topLeft = pos)
    if (read == null) g.peakLabel?.let { (laid, pos) -> drawText(laid, topLeft = pos) }
    cut(ink.word, g.foot)
    for ((laid, pos) in g.underLabels) drawText(laid, topLeft = pos)

    if (read != null) river.at(read.toFloat())?.let { now ->
        val x = at.x(read.toFloat())
        fun line(from: Float, to: Float) {
            val gap = range.firstOrNull { (_, box) -> x in box.left..box.right && box.center.y in from..to }?.second ?: return drawLine(ink.word, Offset(x, from), Offset(x, to), 1.2f * dp)
            if (gap.top > from) drawLine(ink.word, Offset(x, from), Offset(x, gap.top), 1.2f * dp)
            if (gap.bottom < to) drawLine(ink.word, Offset(x, gap.bottom), Offset(x, to), 1.2f * dp)
        }
        line(0f, at.y(now.high))
        drawLine(RiverInk.estimate, Offset(x, at.y(now.high)), Offset(x, at.y(now.low)), 1.2f * dp)
        line(at.y(now.low), g.foot)
        for (y in listOf(at.y(now.high), at.y(now.low))) drawLine(ink.word, Offset(x - 5 * dp, y), Offset(x + 5 * dp, y), 1.6f * dp)
        for ((words, box) in range) drawText(words, topLeft = box.topLeft)
        drawCircle(RiverInk.estimate, 5.4f * dp, Offset(x, at.y(now.value)))
        drawCircle(RiverInk.of(false).stroke, 5.4f * dp, Offset(x, at.y(now.value)), style = Stroke(1.6f * dp))
    }
}

/** [river] with its scale, the numbers of its last hour, the hours under it, and the hour that is [read]. */
internal fun DrawScope.river(river: River, ink: RiverInk, units: DisplayUnits, read: Int?, marks: Float, /** Of the height of the [marks] this belongs to the bar of the system. */ low: Float, letters: Float, measurer: TextMeasurer, label: TextStyle, strong: TextStyle, under: List<Triple<Int, String, String>>, sheet: WashSheet, /** The strongest hour in words. */ peakWord: String?) {
    drawRiver(RiverGeometry.build(river, ink, units, size, marks, low, letters, density, measurer, label, strong, under, peakWord), read, measurer, label, sheet)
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

/** So much paper is around a wash, in dp, for the unevenness of its shores. */
private const val AIR = 6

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
