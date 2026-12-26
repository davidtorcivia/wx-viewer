package zone.disinfo.wx.ui.city

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import zone.disinfo.wx.city.press.CityPage
import zone.disinfo.wx.print.Strokes
import zone.disinfo.wx.print.fall
import zone.disinfo.wx.print.rememberFall
import zone.disinfo.wx.ui.webFont

/** How ten prints hang on one wall: how many in each row, how many would have room in it, and how high a print is at least and at most, in dp. */
internal class DayRows(val rows: List<Int>, private val each: Int?, val least: Float, val most: Float) {
    /** The number of the first print in each row, and behind them how many there are. */
    val first = rows.runningFold(0, Int::plus)

    fun columns(row: Int) = each ?: rows[row]

    fun of(print: Int) = rows.indices.first { print < first[it + 1] }

    companion object {
        /** A lower print is a slit that shows either heads or feet: then the wall goes on under the edge and is pulled. */
        private const val LEAST = 100f

        fun of(lie: PageLie, days: Int): DayRows {
            fun even(each: Int, least: Float, most: Float) = DayRows(List((days + each - 1) / each) { min(each, days - it * each) }, each, least, most)
            return when {
                lie.beside -> even(if (lie.letters > 1.4f) 3 else 5, LEAST, max(LEAST, min(150f, lie.height * .38f)))
                lie.letters > 1.4f && lie.width < 600 -> even(1, 170f, 170f)
                lie.width / lie.letters < 340 -> even(2, LEAST, 190f)
                else -> DayRows(upright(days), null, LEAST, 260f)
            }
        }

        /** The first two days and the last two are broader: those that one looks for, and those that say least. */
        private fun upright(days: Int) = when (days) {
            10 -> listOf(2, 3, 3, 2)
            9 -> listOf(2, 2, 3, 2)
            8 -> listOf(2, 3, 3)
            7 -> listOf(2, 3, 2)
            6 -> listOf(3, 3)
            5 -> listOf(2, 3)
            4 -> listOf(2, 2)
            else -> listOfNotNull(days.takeIf { it > 0 })
        }
    }
}

/** Ten days: all the prints of the wall behind the last hour on one page. One of them, touched, is travelled to. */
@Composable
internal fun TenDays(lie: PageLie, story: PageStory, page: CityPage, fibres: Brush?, motion: Boolean, onClose: () -> Unit, onDay: (PageDay) -> Unit) {
    var past by remember { mutableFloatStateOf(if (motion) 0f else COMING) }
    LaunchedEffect(Unit) { animate(past, COMING, animationSpec = tween((COMING - past).toInt(), easing = LinearEasing)) { v, _ -> past = v } }
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind { paper(WALL, fibres) }.semantics { paneTitle = PageLie.TEN_DAYS }) {
        val high = maxHeight
        val under = max(12f, lie.bottom)
        val top = if (lie.beside) max(16f, lie.top + 6) else max(28f, lie.top + 10)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = high).padding(start = lie.left.dp, end = lie.left.dp, top = top.dp, bottom = under.dp)) {
            fun risen(i: Int) = 1 - (1 - ((past - i * AFTER) / RISE).coerceIn(0f, 1f)).pow(3)
            Wall(lie, story.days, page, motion, high.value - top - under, ::risen, onDay) { Head(lie, story.tenDays, onClose) }
        }
    }
}

@Composable
private fun Head(lie: PageLie, lines: List<String>, onClose: () -> Unit) {
    val density = LocalDensity.current
    val size = min(Face.HEAD.size * lie.letters, lie.width * .085f)
    Row(Modifier.fillMaxWidth().padding(bottom = if (lie.beside) 10.dp else 16.dp), Arrangement.SpaceBetween, Alignment.Top) {
        BasicText(
            PageLie.glued(lines.joinToString(if (lie.beside) " " else "\n")), Modifier.weight(1f).padding(end = 16.dp).semantics { heading() }.lines(size * 1.2f, PageLie.SEAT * size), lie.style(density, Face.HEAD, size * 1.2f, size).copy(SUMI),
        )
        Box(Modifier.height((size * 1.2f).dp).requiredHeight(TAP.dp).widthIn(min = TAP.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClose), Alignment.CenterEnd) {
            Seated("Close", lie, Face.LINK, size * 1.2f, colour = SUMI)
        }
    }
}

/** The [head], and the cards: each a framed print and the words under it. The prints share what height the words leave of [high] dp. */
@Composable
private fun Wall(lie: PageLie, days: List<PageDay>, page: CityPage, motion: Boolean, high: Float, risen: (Int) -> Float, onDay: (PageDay) -> Unit, head: @Composable () -> Unit) {
    val rows = remember(lie, days.size) { DayRows.of(lie, days.size) }
    val view = page.scene
    val strokes = remember(view, days) { days.map { d -> view?.hour(d.day.toEpochDay())?.let { view.strokes(it.toFloat()) } } }
    val seconds = if (motion && strokes.any { it != null }) rememberFall() else null
    Layout({
        head()
        val aside = rememberCoroutineScope()
        val washes = remember(days) { days.map { WashSheet(aside) } }
        days.forEachIndexed { i, day ->
            val rise = Modifier.graphicsLayer { risen(i).let { alpha = it; translationY = (1 - it) * 10 * this.density } }
            Box(rise.drawBehind { card(lie, page, i, day.day.toEpochDay(), strokes[i], seconds?.doubleValue ?: 0.0); wash(washes[i], day) })
            CardWords(lie, day, rise.clearAndSetSemantics {})
            Box(Modifier.clickable(role = Role.Button) { onDay(day) }.semantics {
                contentDescription = PageSpoken.of("${day.name}, ${PageWords.date(day.day)}", day.high?.let { "high $it°" }, listOfNotNull(day.low?.let { "low $it°" }, day.says))
            })
        }
    }, Modifier.fillMaxWidth()) { all, constraints ->
        val gap = (if (lie.beside) 18 else 14).dp.roundToPx()
        val under = 8.dp.roundToPx()
        val air = (if (lie.beside) 10 else 17).dp.roundToPx()
        fun wide(row: Int) = (constraints.maxWidth - gap * (rows.columns(row) - 1)) / rows.columns(row)
        val top = all[0].measure(Constraints(maxWidth = constraints.maxWidth))
        val cards = all.drop(1).chunked(3)
        // First the words, then the prints fill what is left.
        val words = cards.mapIndexed { i, (_, text) -> text.measure(Constraints(maxWidth = wide(rows.of(i)))) }
        val texts = rows.rows.indices.map { r -> under + (rows.first[r] until rows.first[r + 1]).maxOf { words[it].height } }
        val left = high.dp.roundToPx() - top.height - texts.sum() - air * max(0, texts.size - 1)
        val print = (left / max(1, texts.size)).coerceIn(rows.least.dp.roundToPx(), rows.most.dp.roundToPx())
        val tops = texts.runningFold(top.height) { y, text -> y + print + text + air }
        val prints = cards.mapIndexed { i, (box) -> box.measure(Constraints.fixed(wide(rows.of(i)), print)) }
        val touches = cards.mapIndexed { i, (_, _, box) -> box.measure(Constraints.fixed(wide(rows.of(i)), print + texts[rows.of(i)])) }
        layout(constraints.maxWidth, max(top.height, tops.last() - air)) {
            top.place(0, 0)
            for (i in cards.indices) rows.of(i).let { r ->
                val x = (i - rows.first[r]) * (wide(r) + gap)
                prints[i].place(x, tops[r])
                words[i].place(x, tops[r] + print + under)
                touches[i].place(x, tops[r])
            }
        }
    }
}

/** One framed print, cut out of the picture of its [day]. What falls in it goes on falling. */
private fun DrawScope.card(lie: PageLie, page: CityPage, i: Int, day: Long, strokes: Strokes?, seconds: Double) {
    val frame = Rect(Offset.Zero, size)
    print(frame)
    val inner = frame.deflate(5 * density)
    val print = page.prints[day] ?: return
    val view = page.scene ?: return
    val broad = lie.width - lie.panel
    val cut = view.cut(i, day, inner.width / inner.height, broad, lie.height * print.share) ?: return
    val scale = inner.width / density / cut.width
    val at = inner.topLeft - Offset(cut.left, cut.top) * (scale * density)
    picture(print, inner, at, broad * scale, lie.height * scale)
    if (strokes != null) clipRect(inner) { fall(strokes, seconds, at, density * scale) }
}

/** The rain of [day] in wash over the picture of its card; a dry day has none. */
private fun DrawScope.wash(sheet: WashSheet, day: PageDay) {
    val rain = day.rain ?: return
    with(sheet) { lay(day, Rect(Offset.Zero, size).deflate(5 * density)) { width, height -> Wash.shower(width, height, rain.inches, rain.chance, day.day.dayOfYear) } }
}

/** "Thu 2  58° 45°", the day in stronger letters, and what the day will be. The first one has its month too. */
@Composable
private fun CardWords(lie: PageLie, day: PageDay, modifier: Modifier) {
    val line = 18.4f * lie.letters
    val size = Face.CARD.size * lie.letters
    val name = if (day.name == TODAY) "$TODAY, ${PageWords.date(day.day)}" else day.short
    val says = buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight(Face.LINK.weight), fontFamily = webFont(size, Face.LINK.weight))) { append(name) }
        listOfNotNull(day.high, day.low).takeIf { it.isNotEmpty() }?.let { append(it.joinToString("\u00a0", "  ") { t -> "$t°" }) }
        day.says?.let { append("\n${PageLie.glued(it)}") }
    }
    BasicText(says, modifier.lines(line, PageLie.SEAT * size), lie.style(LocalDensity.current, Face.CARD, line).copy(SUMI))
}

private const val TODAY = "Today"

/** Milliseconds: how long a card rises, how much later the next one does, and all of it. */
private const val RISE = 300f
private const val AFTER = 18f
private const val COMING = RISE + 10 * AFTER
