package zone.disinfo.wx.ui.rooms

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import kotlin.math.abs
import kotlin.math.roundToInt
import zone.disinfo.wx.data.DisplayUnits
import zone.disinfo.wx.ui.city.PAPER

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

/** The colours of the water, and of what is written on the land. */
internal class RiverInk(val shallows: Color, val channel: Color, val run: Color, val bank: Color, val word: Color, val rule: Color) {
    companion object {
        private val ESTIMATE = Color(0xfffaf3de)
        private val DAY = RiverInk(Color(0xff80aabe), Color(0xff2e6698), Color(0xff28527e), Color(0xff2e2e2e), Color(0xff111a2a), Color(30, 34, 40, 61))
        private val NIGHT = RiverInk(Color(0xff5c789c), Color(0xff223e6c), Color(0xff8ca0bc), Color(0xff0a0f1c), PAPER, Color(250, 243, 222, 66))

        fun of(at: RoomLie) = if (at.isPale) NIGHT else DAY
        val estimate get() = ESTIMATE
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

internal fun band(upper: List<Offset>, lower: List<Offset>, flat: Boolean) = Path().apply {
    curve(upper, flat)
    curve(lower.reversed(), flat, move = false)
    close()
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
    fun line(hours: List<Pair<Float, Double>>) = hours.map { (h, v) -> Offset(x(h), y(v)) }
}

/** [river] with its scale, the numbers of its last hour, the hours under it, and the hour that is [read]. */
internal fun DrawScope.river(river: River, ink: RiverInk, units: DisplayUnits, read: Int?, marks: Float, letters: Float, measurer: TextMeasurer, label: TextStyle, strong: TextStyle, under: List<Triple<Int, String, String>>, /** The strongest hour in words. */ peakWord: String?) {
    val at = RiverPlace(river, size, marks, letters, density)
    val flat = river.subject.falls
    val dp = density
    val end = at.x(river.last.toFloat())
    fun put(text: String, style: TextStyle, x: Float, middle: Float, align: Float) {
        val laid = measurer.measure(text, style.copy(color = ink.word), softWrap = false, maxLines = 1)
        drawText(laid, topLeft = Offset((x - align * laid.size.width).coerceIn(4 * dp, (size.width - laid.size.width - 4 * dp).coerceAtLeast(4 * dp)), middle - laid.size.height / 2f))
    }
    val right = river.subject == Subject.Wind || river.subject == Subject.RainBy3
    val estimate = at.line(river.hours.map { it.hour to it.value })
    // The scale: thin cuts in the land with one number each, but none where the estimate runs.
    for (tick in river.ticks) {
        val y = at.y(tick)
        drawRect(ink.rule, Offset(0f, y - .4f * dp), Size(end, .8f * dp))
        val from = if (right) end - 56 * dp else at.x(0f) - 4 * dp
        val isFree = estimate.none { it.x in from..from + 56 * dp && abs(it.y - y + 9 * dp) < 13 * dp }
        if (tick != 0.0 && isFree) put(tickWord(river, tick, units), label, if (right) end - 7 * dp else at.x(0f), y - 9 * letters * dp, if (right) 1f else 0f)
    }
    if (!river.isDry) clipRect(right = end + 6 * dp) { water(river, at, ink, flat, estimate) }
    // The last hour, each number at its own height, a small cut leading to it; where they would touch only the estimate is said.
    river.at(river.last.toFloat())?.takeIf { river.subject != Subject.RainBy3 }?.let { last ->
        val three = listOf(last.high to false, last.value to true, last.low to false).filter { it.second || river.subject.figures(it.first, units) != river.subject.figures(last.value, units) }
        val apart = three.zipWithNext().all { (a, b) -> at.y(b.first) - at.y(a.first) >= 18 * letters * dp }
        for ((value, isEstimate) in if (apart) three else three.filter { it.second }) {
            val y = at.y(value)
            drawLine(ink.word, Offset(end + 7 * dp, y), Offset(end + 14 * dp, y), 1.2f * dp)
            put(river.subject.figures(value, units) + if (river.subject == Subject.Temperature) "°" else "", if (isEstimate) strong else label, end + 17 * dp, y, 0f)
        }
    }
    if (read == null && peakWord != null) river.peak?.let { peak ->
        val x = at.x(peak.hour)
        val over = river.runs.flatten().filter { abs(at.x(it.first) - x) < 50 * dp }.maxOfOrNull { it.second } ?: peak.high
        put(peakWord, label, x, at.y(maxOf(over, peak.high)) - 14 * letters * dp, .5f)
    }
    val foot = size.height - marks
    var free = 0f
    for ((h, word, value) in under) {
        val broad = measurer.measure(word, label, softWrap = false).size.width
        val left = at.x(h.toFloat()) - if (h == 0) 0f else broad / 2f
        if (left < free || left + broad > size.width) continue
        free = left + broad + 10 * dp
        put(word, label, left, foot + marks * .27f, 0f)
        put(value, strong, at.x(h.toFloat()), foot + marks * .74f, if (h == 0) 0f else .5f)
    }
    if (read != null) river.at(read.toFloat())?.let { now ->
        val x = at.x(read.toFloat())
        drawLine(ink.word, Offset(x, 0f), Offset(x, at.y(now.high)), 1.2f * dp)
        drawLine(RiverInk.estimate, Offset(x, at.y(now.high)), Offset(x, at.y(now.low)), 1.2f * dp)
        drawLine(ink.word, Offset(x, at.y(now.low)), Offset(x, foot), 1.2f * dp)
        for (y in listOf(at.y(now.high), at.y(now.low))) drawLine(ink.word, Offset(x - 5 * dp, y), Offset(x + 5 * dp, y), 1.6f * dp)
        drawCircle(RiverInk.estimate, 5.4f * dp, Offset(x, at.y(now.value)))
        drawCircle(ink.bank, 5.4f * dp, Offset(x, at.y(now.value)), style = Stroke(1.6f * dp))
    }
}

private fun tickWord(river: River, tick: Double, units: DisplayUnits): String {
    val text = if (tick == Math.rint(tick)) tick.toLong().toString() else tick.toBigDecimal().setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    return text + if (river.subject == Subject.Temperature) "°" else if (tick == river.ticks.last()) " ${river.subject.unit(units)}" else ""
}

private fun DrawScope.water(river: River, at: RiverPlace, ink: RiverInk, flat: Boolean, estimate: List<Offset>) {
    val dp = density
    val runs = river.runs.map { run -> Path().apply { curve(at.line(run), flat) } }
    val thin = Stroke(.95f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round)
    // The runs that leave the water, as rills over the land.
    for (run in runs) drawPath(run, ink.run, style = thin)
    /** Where all agree the stream is still seen: never narrower than [least], evenly round its true middle. */
    fun stream(high: (RiverHour) -> Double, low: (RiverHour) -> Double, least: Float): Pair<List<Offset>, List<Offset>> {
        val upper = at.line(river.hours.map { it.hour to high(it) }).toMutableList()
        val lower = at.line(river.hours.map { it.hour to low(it) }).toMutableList()
        for (i in upper.indices) if (lower[i].y - upper[i].y < least) {
            val middle = (lower[i].y + upper[i].y) / 2
            upper[i] = upper[i].copy(y = middle - least / 2)
            lower[i] = lower[i].copy(y = middle + least / 2)
        }
        return upper to lower
    }
    val (high, low) = stream({ it.high }, { it.low }, 5 * dp)
    val (deepHigh, deepLow) = stream({ it.channelHigh }, { it.channelLow }, 3.4f * dp)
    val body = band(high, low, flat)
    clipPath(body) {
        drawPath(body, ink.shallows)
        drawPath(band(deepHigh, deepLow, flat), ink.channel)
        for (run in runs) drawPath(run, RiverInk.estimate, .62f, Stroke(.85f * dp, join = StrokeJoin.Round))
    }
    for (bank in listOf(high, low)) drawPath(Path().apply { curve(bank, flat) }, ink.bank, style = Stroke(1.35f * dp, join = StrokeJoin.Round))
    drawPath(Path().apply { curve(estimate, flat) }, RiverInk.estimate, style = Stroke(2.7f * dp, join = StrokeJoin.Round))
}
