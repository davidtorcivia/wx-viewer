package zone.disinfo.wx.ui.city

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import zone.disinfo.wx.city.press.PictureCase
import zone.disinfo.wx.city.press.StripAxis
import zone.disinfo.wx.sheet.StripPrint

/** Which hours of the strip have a name under them, and where a day begins. Places are those of [StripAxis]. */
internal object StripHours {
    /** Dp that stay free between two names, and after "Now". */
    private const val GAP = 5f
    private const val AFTER_NOW = 7f
    private val STEPS = intArrayOf(3, 6, 12, 24)

    /**
     * The numbers of the hours that are named: now, and every third of the clock, or every sixth, twelfth or only midnight, whatever leaves room between names
     * that are so [broad]. Where the clocks change two of them come closer than that: there one name is missing, and never that of a midnight.
     */
    fun named(hours: List<PageHour>, broad: (Int) -> Float): List<Int> {
        fun x(i: Int) = StripAxis.x(hours[i].at.toFloat())
        fun of(step: Int) = (1 until hours.size).filter { hours[it].clock % step == 0 && x(it) > x(0) + broad(0) + AFTER_NOW }
        val step = STEPS.firstOrNull { s -> of(s).all { broad(it) + GAP <= s * StripAxis.HOUR } } ?: STEPS.last()
        val all = arrayListOf(0)
        for (i in of(step)) {
            if (x(i) < x(all.last()) + broad(all.last()) + GAP) if (hours[i].clock == 0) all.removeAt(all.lastIndex) else continue
            all += i
        }
        return all
    }
}

/** A name on the strip and what stands under it, ready to be drawn. [x] in dp on [StripAxis]. */
private class Label(val stop: Int, val x: Float, val broad: Float, val name: TextLayoutResult, val under: List<Pair<TextLayoutResult, Float>>, val isNow: Boolean) {
    val seen = Animatable(1f)
}

private class DayName(val x: Float, val name: TextLayoutResult)

private class StripLetters(val labels: List<Label>, val days: List<DayName>)

private fun letters(lie: PageLie, story: PageStory, measurer: TextMeasurer, density: Density): StripLetters {
    fun set(text: String, face: Face, line: Float) = measurer.measure(text, lie.style(density, face, line), softWrap = false, maxLines = 1)
    fun TextLayoutResult.broad() = size.width / density.density
    fun label(stop: Int, x: Float, name: TextLayoutResult, value: Int?, low: Int?): Label {
        val high = value?.let { set("$it°", Face.TEMPERATURE, 20 * lie.letters) }
        val under = listOfNotNull(high?.let { it to 0f }, low?.takeIf { high != null }?.let { set("$it°", Face.LOW, 20 * lie.letters) to high!!.broad() + .4f * Face.LOW.size * lie.letters })
        return Label(stop, x, max(name.broad(), under.lastOrNull()?.let { (t, at) -> at + t.broad() } ?: 0f), name, under, stop == 0)
    }
    val hours = story.hours.mapIndexed { i, h -> lazy { label(i, StripAxis.x(h.at.toFloat()), set(PageLie.glued(h.label), if (i == 0) Face.NOW else Face.HOUR, 18 * lie.letters), h.number, null) } }
    val labels = StripHours.named(story.hours) { hours[it].value.broad }.map { hours[it].value }.toMutableList()
    val wall = story.stops.drop(story.hours.size).filterIsInstance<PageDay>()
    wall.forEachIndexed { i, d ->
        val x = StripAxis.x(d.at.toFloat())
        if (labels.last().run { this.x + broad } + 5 <= x) labels += label(story.hours.size + i, x, set(d.short, Face.TEMPERATURE, 18 * lie.letters), d.high, d.low)
    }
    val begins = story.hours.filter { it.begins != null }.map { it.at to it.begins!! } + listOfNotNull(wall.firstOrNull()?.takeIf { it.at - 12 > story.hours.last().at }?.let { it.at - 12 to it.short })
    return StripLetters(labels, begins.map { (at, name) -> DayName(StripAxis.x(at.toFloat()), set(name, Face.NOW, 18 * lie.letters)) })
}

/**
 * The strip of hours that runs under its pin, with hours and temperatures under it. It has a scale of its own, and is a small copy of the page's movement: pull it, throw it, or touch
 * the hour that is meant. Nothing here is composed while the hours turn. [ink] is that of the foot, [now] the red of its first hour.
 */
@Composable
internal fun HourStrip(lie: PageLie, story: PageStory, turn: PageTurn, painter: StripPrint?, ink: Color, now: Color, moving: Boolean) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer(160)
    // Where nobody has forecast an hour there is no strip of them, and no empty one.
    if (story.stops.size < 2) return
    val letters = remember(lie, story, density) { letters(lie, story, measurer, density) }
    var printed by remember { mutableStateOf(emptyList<ImageBitmap?>()) }
    LaunchedEffect(painter, density.density) {
        if (painter == null) return@LaunchedEffect
        val pieces = arrayOfNulls<ImageBitmap>((painter.wide + PIECE - 1) / PIECE)
        val isFirst = printed.isEmpty()
        val seen = StripAxis.x(turn.hour) + lie.room / 2
        val order = pieces.indices.sortedBy { abs((it + .5f) * PIECE - seen) }
        // Paint visible chunks first in parallel (4 workers) so the hour strip appears almost instantly.
        for (batch in order.chunked(4)) {
            val done = coroutineScope {
                batch.map { i ->
                    async(Dispatchers.Default) {
                        val left = i * PIECE
                        i to painter.paint(left, min(PIECE, painter.wide - left), density.density).let(PictureCase.System::bitmap)?.asImageBitmap()
                    }
                }.map { it.await() }
            }
            for ((i, bmp) in done) {
                if (bmp == null) return@LaunchedEffect
                pieces[i] = bmp
            }
            if (isFirst) printed = pieces.toList()
        }
        printed = pieces.toList()
    }
    fun from() = StripAxis.PIN - StripAxis.x(turn.hour)
    LaunchedEffect(letters, turn, moving) {
        // Names go softly at both ends of the page, before they are cut.
        var isFirst = true
        snapshotFlow { letters.labels.map { l -> (l.x + from()).let { it >= StripAxis.PIN - 3 && it + l.broad <= lie.room - 6 } } }.collect { all ->
            letters.labels.forEachIndexed { i, l ->
                val to = if (all[i]) 1f else 0f
                if (isFirst || !moving) l.seen.snapTo(to) else if (l.seen.targetValue != to) launch { l.seen.animateTo(to, tween(160)) }
            }
            isFirst = false
        }
    }
    Box(
        Modifier.offset(y = lie.foot.dp).width(lie.room.dp).height(lie.reel.dp).clipToBounds().clearAndSetSemantics {}
            .stripStrokes(lie, turn, scope) { at ->
                val x = at.x / density.density - from()
                val name = if (at.y / density.density < lie.strip - 4) null else letters.labels.filter { it.seen.targetValue > 0 && x >= it.x - 7 && x <= it.x + it.broad + 7 }.minByOrNull { abs(it.x + it.broad / 2 - x) }
                turn.travel(scope, name?.stop ?: turn.stopAt(StripAxis.hour(x)))
            },
    ) {
        val soft = if (lie.beside) 10f else 8f
        val pinPath = remember(density.density) {
            val dp = density.density
            val x = StripAxis.PIN * dp
            Path().apply { moveTo(x - 4.5f * dp, 0f); lineTo(x + 4.5f * dp, 0f); lineTo(x, 6 * dp); close() }
        }
        Box(
            Modifier.width(lie.room.dp).height(lie.strip.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
                val dp = this.density
                val fadeBrush = if (lie.rows != FootRows.Fold) Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - soft * dp, size.height) else null
                val up = if (lie.beside) 0f else (-4 * dp).roundToInt().toFloat()
                onDrawBehind {
                    val left = from() * dp
                    drawRect(BARE)
                    printed.forEachIndexed { i, p ->
                        val x = left + i * PIECE * dp
                        if (p != null && x < size.width && x + p.width > 0) drawImage(p, Offset(x.roundToInt().toFloat(), up))
                    }
                    if (fadeBrush != null) drawRect(fadeBrush, blendMode = BlendMode.DstIn)
                }
            }
        )
        Canvas(Modifier.fillMaxSize()) {
            val dp = this.density
            val left = from()
            // The strip lies on the page: its cut edge.
            for ((colour, y, high) in EDGES) drawRect(colour, Offset(0f, y * dp), Size(size.width, high * dp), alpha = .92f)
            /** Letters of [size] in a line that begins at [top] dp, on the baseline of all others. */
            fun seated(text: TextLayoutResult, size: Float, top: Float, high: Float) = (top + (high / 2 + PageLie.SEAT * size) * lie.letters) * dp - text.firstBaseline
            val line = 18 * lie.letters * dp
            if (lie.rows != FootRows.Fold) {
                for (d in letters.days) {
                    val x = (left + d.x) * dp
                    // At its midnight it begins at the pin; an hour later it has gone, before anybody sees it cut.
                    val a = ((left + d.x - StripAxis.PIN) / (.8f * StripAxis.HOUR) + 1).coerceIn(0f, 1f)
                    // Nor at the other end: it comes when all of it is there.
                    val whole = ((size.width - x - d.name.size.width - 13.2f * dp) / (.8f * StripAxis.HOUR * dp)).coerceIn(0f, 1f)
                    if (x > size.width || a * whole <= 0f) continue
                    val y = (if (lie.beside) 5 else 3) * dp
                    drawRect(NIGHT, Offset(x, y), Size(d.name.size.width + 13.2f * dp, line), alpha = a * whole)
                    drawRect(DAY_NAME, Offset(x, y), Size(1.2f * dp, line), alpha = .75f * a * whole)
                    drawText(d.name, DAY_NAME, Offset(x + 7.2f * dp, seated(d.name, Face.NOW.size, y / dp, 18f)), a * whole)
                }
                val y = lie.strip - 1
                for (l in letters.labels) {
                    val a = l.seen.value
                    if (a <= 0f) continue
                    val x = (left + l.x) * dp
                    drawText(l.name, if (l.isNow) now else ink, Offset(x, seated(l.name, if (l.isNow) Face.NOW.size else if (l.stop < story.hours.size) Face.HOUR.size else Face.TEMPERATURE.size, y, 18f)), a)
                    for ((text, at) in l.under) drawText(text, ink, Offset(x + at * dp, seated(text, Face.TEMPERATURE.size, y + 18 * lie.letters, 20f)), a)
                }
            }
            // The pin, with a pale rim.
            val foot = (if (lie.rows == FootRows.Fold) 3 else lie.strip.toInt() - 5) * dp
            val x = StripAxis.PIN * dp
            if (lie.rows != FootRows.Fold) drawRect(RIM, Offset(x - 1.75f * dp, .25f * dp), Size(3.5f * dp, foot + .5f * dp))
            drawRect(PIN, Offset(x - dp, dp), Size(2 * dp, foot - dp))
            drawPath(pinPath, PIN)
        }
    }
}

/** Sideways the strip follows the finger by its own scale; a stroke up that begins here is left to the page. [onTap]: where. */
private fun Modifier.stripStrokes(lie: PageLie, turn: PageTurn, scope: CoroutineScope, onTap: (Offset) -> Unit): Modifier = pointerInput(lie, turn) {
    if (lie.rows == FootRows.Fold) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown()
        turn.hold()
        val pace = Pace()
        pace.add(down)
        val grip = StripAxis.x(turn.hour)
        var pulls = false
        while (true) {
            val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (finger.changedToUp()) {
                if (pulls) turn.releaseStrip(scope, -pace.of(finger).x / density) else onTap(finger.position)
                finger.consume()
                break
            }
            val way = finger.position - down.position
            if (!pulls) {
                if (abs(way.y) > 7 * density && abs(way.y) > abs(way.x) * 1.1f) break
                if (abs(way.x) < 4 * density) continue
                pulls = true
            }
            pace.add(finger)
            turn.strip(grip - way.x / density)
            finger.consume()
        }
    }
}

private const val PIECE = 256
internal val BARE = Color(0xffe2d8bc)
private val EDGES = listOf(Triple(Color(0xff22272b), 0f, .9f), Triple(Color(0xffe6dcc0), .9f, 1.4f), Triple(Color(0xff22272b), 2.3f, .7f))
private val DAY_NAME = Color(0xfff4ecd6)
private val NIGHT = Color(28, 37, 60, 189)
private val PIN = Color(0xffc8412c)
private val RIM = Color(240, 232, 208, 140)
/** "Now" under the strip, on the dark foot and on paper. */
internal val NOW_ON_DARK = Color(0xfff7b09f)
internal val NOW_ON_PAPER = Color(0xff9c2a18)
