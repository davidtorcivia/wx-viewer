package zone.disinfo.wx.ui.city

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Details: the facts of an hour or a day on a sheet of paper. [PageView] lays it over the foot and pulls it up; it is as high as its facts need. Its upper margin carries the [sky] of
 * the hour, wiped away downwards as a printer does it. [keep]: so high, in dp, it may be before it hides the number.
 */
@Composable
internal fun DetailsSheet(lie: PageLie, of: () -> PageStop, fibres: Brush?, sky: () -> Color, keep: Float, onClose: () -> Unit) {
    val stop = of()
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().semantics { paneTitle = stop.title }.drawBehind { paper(CARD, fibres) }) {
        // Here a finger finds the sheet even where the facts can be pulled themselves.
        Box(Modifier.fillMaxWidth().height(MARGIN_HIGH.dp).drawBehind { wipe(sky()) })
        Column(
            Modifier.weight(1f, fill = false).drawWithContent {
                drawContent()
                if (scroll.canScrollForward) drawRect(Brush.verticalGradient(listOf(CARD.copy(alpha = 0f), CARD), size.height - 30 * this.density, size.height - 4 * this.density), Offset(0f, size.height - 30 * this.density), Size(size.width, 30 * this.density))
            }.verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(start = lie.left.dp, end = lie.left.dp, bottom = 12.dp),
        ) {
            // Large, but no word of it is ever broken.
            val size = min(Face.HEAD.size * lie.letters, (lie.width - lie.panel) * .085f)
            Row(Modifier.fillMaxWidth()) {
                BasicText(PageLie.glued(stop.title), Modifier.weight(1f).padding(top = 5.6.dp, bottom = 11.2.dp, end = 12.dp).semantics { heading() }.lines(size * 1.15f, PageLie.SEAT * size), lie.style(density, Face.HEAD, size * 1.15f, size).copy(SUMI))
                Box(
                    Modifier.offset(y = (5.6f + size * .575f - TAP / 2).dp).size((Face.LINK.size * 3 * lie.letters).coerceAtLeast(FINGER).dp, TAP.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClose),
                    Alignment.CenterEnd,
                ) { Seated("Close", lie, Face.LINK, 20 * lie.letters, colour = SUMI) }
            }
            Facts(lie, stop.facts, keep - MARGIN_HIGH - 12)
        }
    }
}

/** Name and value of each fact with a hand-ruled line over them. The rows stand closer where otherwise the number would be hidden; [keep]: so high, in dp, they and the title may be. */
@Composable
private fun Facts(lie: PageLie, facts: List<PageFact>, keep: Float) {
    val density = LocalDensity.current
    val line = 20 * lie.letters
    val seat = PageLie.SEAT * Face.FACT.size * lie.letters
    // With large letters there is no room beside a name.
    val under = lie.letters > 1.4f
    Layout({
        for (fact in facts) {
            Box(Modifier.drawBehind { rule() })
            BasicText(PageLie.glued(fact.name), Modifier.lines(line, seat), lie.style(density, Face.FACT, line).copy(SUMI))
            BasicText(PageLie.glued(fact.says), Modifier.lines(line, seat), lie.style(density, Face.VALUE, line).copy(SUMI, textAlign = if (under) TextAlign.Start else TextAlign.End))
        }
    }, Modifier.fillMaxWidth()) { texts, constraints ->
        val wide = constraints.maxWidth
        val gap = 16.dp.roundToPx()
        val rules = texts.filterIndexed { i, _ -> i % 3 == 0 }.map { it.measure(Constraints.fixed(wide, 3.dp.roundToPx())) }
        val rows = texts.chunked(3).map { (_, name, value) ->
            val a = name.measure(Constraints(maxWidth = if (under) wide else wide / 2))
            a to value.measure(Constraints(maxWidth = if (under) wide else wide - a.width - gap))
        }
        fun high(row: Pair<Placeable, Placeable>) = if (under) row.first.height + row.second.height else max(row.first.height, row.second.height)
        val text = rows.sumOf(::high)
        // The title takes a line and its two gaps.
        val room = (keep - 17 - Face.HEAD.size * lie.letters * 1.15f).dp.toPx()
        val pad = (PADS.firstOrNull { text + 2 * rows.size * it.dp.toPx() <= room } ?: PADS[0]).dp.toPx()
        val tops = ArrayList<Int>()
        var y = 0f
        for (row in rows) {
            tops += y.roundToInt()
            y += high(row) + 2 * pad
        }
        layout(wide, y.roundToInt()) {
            rows.forEachIndexed { i, (a, b) ->
                val top = (tops[i] + pad).roundToInt()
                rules[i].place(0, tops[i])
                a.place(0, top)
                b.place(if (under) 0 else wide - b.width, if (under) top + a.height else top)
            }
        }
    }
}

/** Half the air of a row, in dp, from the wide to the close. */
private val PADS = floatArrayOf(8f, 7f, 6f, 5.1f, 4.3f)

private const val MARGIN_HIGH = 34f

/** The colour of the sky, wiped away downwards, and the handle in it. */
private fun DrawScope.wipe(sky: Color) {
    drawRect(Brush.verticalGradient(listOf(sky, sky.copy(alpha = 0f))), alpha = .82f)
    drawRect(SUMI, size = size.copy(height = density))
    val long = 34 * density
    val at = Offset((size.width - long) / 2, 8 * density)
    drawRoundRect(Color(43, 42, 40, 90), at - Offset(.5f, .5f) * density, Size(long + density, 4 * density), CornerRadius(2 * density))
    drawRoundRect(Color(0xfff3ecd8), at, Size(long, 3 * density), CornerRadius(1.5f * density))
}

/** A line as a hand rules it: nowhere quite as thick as elsewhere. The points are those of the web page, on a sheet of 346 x 3. */
private fun DrawScope.rule() {
    val path = Path()
    RULE.forEachIndexed { i, (x, y) -> (x / 346 * size.width to y / 3 * size.height).let { (a, b) -> if (i == 0) path.moveTo(a, b) else path.lineTo(a, b) } }
    path.close()
    drawPath(path, Color(53, 50, 45, 158))
}

private val RULE = listOf(
    0f to 1.1f, 40f to .9f, 96f to 1.3f, 150f to 1f, 212f to 1.2f, 268f to .8f, 346f to 1.1f, 346f to 1.9f, 300f to 1.7f, 240f to 2f, 180f to 1.8f, 120f to 2.1f, 60f to 1.7f, 0f to 1.9f,
)
