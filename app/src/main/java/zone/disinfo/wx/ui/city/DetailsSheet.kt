package zone.disinfo.wx.ui.city

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import zone.disinfo.wx.ui.Wx

/**
 * Details: the facts of an hour or a day on a sheet of paper. [PageView] lays it over the foot and pulls it up; it is as high as its facts need. Its upper margin carries the [sky] of
 * the hour, wiped away downwards as a printer does it. [keep]: so high, in dp, it may be before it hides the number.
 */
@Composable
internal fun DetailsSheet(lie: PageLie, of: () -> PageStop, fibres: Brush?, sky: () -> Color, keep: Float, onClose: () -> Unit, onLink: (String) -> Unit = {}) {
    val stop = of()
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    val dark = Wx.colors.dark
    val card = if (dark) NIGHT_CARD else CARD
    val ink = if (dark) NIGHT_INK else SUMI
    val ruleColor = if (dark) NIGHT_RULE else DAY_RULE
    val ribbon = (stop as? PageHour)?.rainRibbon
    Column(
        Modifier.fillMaxWidth()
            .semantics { paneTitle = stop.title }
            .drawBehind { paper(card, fibres) }
            .pointerInput(Unit) { detectTapGestures {} }
    ) {
        // Here a finger finds the sheet even where the facts can be pulled themselves.
        Box(Modifier.fillMaxWidth().height(MARGIN_HIGH.dp).drawBehind { wipe(sky(), ink) })
        Column(
            Modifier.weight(1f, fill = false).drawWithContent {
                drawContent()
                if (scroll.canScrollForward) drawRect(Brush.verticalGradient(listOf(card.copy(alpha = 0f), card), size.height - 30 * this.density, size.height - 4 * this.density), Offset(0f, size.height - 30 * this.density), Size(size.width, 30 * this.density))
            }.verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(start = lie.left.dp, end = lie.left.dp, bottom = 12.dp),
        ) {
            // Large, but no word of it is ever broken.
            val size = min(Face.HEAD.size * lie.letters, (lie.width - lie.panel) * .085f)
            Row(Modifier.fillMaxWidth()) {
                BasicText(PageLie.glued(stop.title), Modifier.weight(1f).padding(top = 5.6.dp, bottom = if (stop.almanac != null || ribbon != null) 4.dp else 11.2.dp, end = 12.dp).semantics { heading() }.lines(size * 1.15f, PageLie.SEAT * size), lie.style(density, Face.HEAD, size * 1.15f, size).copy(ink))
                // The word stands at the middle of the title. What would reach over the edge of the sheet is cut off there, for the finger too, so the place to touch begins at the edge.
                val over = 5.6f + size * .575f - TAP / 2
                Box(
                    Modifier.offset(y = max(0f, over).dp).size((Face.LINK.size * 3 * lie.letters).coerceAtLeast(FINGER).dp, TAP.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClose),
                    Alignment.CenterEnd,
                ) { Seated("Close", lie, Face.LINK, 20 * lie.letters, Modifier.offset(y = min(0f, over).dp), colour = ink) }
            }
            stop.almanac?.let { meta ->
                BasicText(
                    meta,
                    Modifier.fillMaxWidth().padding(bottom = if (ribbon != null) 8.dp else 10.dp),
                    lie.style(density, Face.DATE, 17 * lie.letters).copy(ink.copy(alpha = .72f)),
                )
            }
            if (ribbon != null) {
                NowcastRibbonBar(lie, ribbon, ink, ruleColor, dark)
            }
            val extra = (if (stop.almanac != null) 22f else 0f) + (if (ribbon != null) 46f else 0f)
            Facts(lie, stop.facts, keep - MARGIN_HIGH - 12 - extra, ink, ruleColor) { page ->
                onClose()
                onLink(page)
            }
        }
    }
}

/** 60-minute woodblock ink intensity ribbon showing minute-by-minute arrival, peak, and clearing. */
@Composable
private fun NowcastRibbonBar(lie: PageLie, ribbon: RadarHours.NowcastRibbon, ink: Color, ruleColor: Color, dark: Boolean) {
    val density = LocalDensity.current
    val barColor = when {
        ribbon.snow && dark -> Color(0xff9bb9d4)
        ribbon.snow -> Color(0xff526b82)
        dark -> Color(0xff7ca5cc)
        else -> Color(0xff2c4d6e)
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        BasicText(
            ribbon.line,
            Modifier.padding(bottom = 5.dp),
            lie.style(density, Face.FACT, 18 * lie.letters).copy(ink),
        )
        Box(
            Modifier.fillMaxWidth().height(20.dp).drawBehind {
                val n = ribbon.minutes.size.coerceAtLeast(1)
                val step = size.width / n
                val barW = (step * 0.72f).coerceAtLeast(1.2f * this.density)
                val base = size.height - 2 * this.density
                val maxH = (size.height - 4 * this.density).coerceAtLeast(4f)
                drawRect(ruleColor, Offset(0f, base), Size(size.width, 1f * this.density))
                for (mark in listOf(15, 30, 45)) {
                    val mx = mark * step
                    drawRect(ruleColor, Offset(mx, base - 3 * this.density), Size(1f * this.density, 5 * this.density))
                }
                for (i in 0 until n) {
                    val v = ribbon.minutes[i]
                    if (v <= 0.01f) continue
                    val h = (v * maxH).coerceAtLeast(2.5f * this.density)
                    drawRoundRect(
                        barColor.copy(alpha = 0.42f + 0.56f * v),
                        Offset(i * step, base - h),
                        Size(barW, h),
                        CornerRadius(barW * 0.4f),
                    )
                }
            }
        )
    }
}

/** Name and value of each fact with a hand-ruled line over them. The rows stand closer where otherwise the number would be hidden; [keep]: so high, in dp, they and the title may be. */
@Composable
private fun Facts(lie: PageLie, facts: List<PageFact>, keep: Float, ink: Color, ruleColor: Color, onLink: (String) -> Unit) {
    val density = LocalDensity.current
    val line = 20 * lie.letters
    val seat = PageLie.SEAT * Face.FACT.size * lie.letters
    // With large letters there is no room beside a name.
    val under = lie.letters > 1.4f
    val ruleMod = remember(ruleColor) {
        Modifier.drawWithCache {
            val path = Path().apply {
                RULE.forEachIndexed { i, (x, y) ->
                    val a = x / 346f * size.width
                    val b = y / 3f * size.height
                    if (i == 0) moveTo(a, b) else lineTo(a, b)
                }
                close()
            }
            onDrawBehind { drawPath(path, ruleColor) }
        }
    }
    Layout({
        for (fact in facts) {
            Box(ruleMod)
            BasicText(PageLie.glued(fact.name), Modifier.lines(line, seat), lie.style(density, Face.FACT, line).copy(ink))
            val link = fact.link
            val valueStyle = lie.style(density, Face.VALUE, line).copy(
                ink,
                textAlign = if (under) TextAlign.Start else TextAlign.End,
                textDecoration = if (link != null) TextDecoration.Underline else TextDecoration.None,
            )
            val valueMod = if (link != null) {
                Modifier.clickable(remember(link) { MutableInteractionSource() }, null, onClickLabel = "Open $link", role = Role.Button) { onLink(link) }.lines(line, seat)
            } else Modifier.lines(line, seat)
            BasicText(PageLie.glued(fact.says), valueMod, valueStyle)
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
        val pad = (PADS.firstOrNull { text + 2 * rows.size * it.dp.toPx() <= room } ?: PADS.last()).dp.toPx()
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
private fun DrawScope.wipe(sky: Color, ink: Color) {
    drawRect(Brush.verticalGradient(listOf(sky, sky.copy(alpha = 0f))), alpha = .82f)
    drawRect(ink.copy(alpha = .55f), size = size.copy(height = density))
    val long = 34 * density
    val at = Offset((size.width - long) / 2, 8 * density)
    drawRoundRect(Color(43, 42, 40, 90), at - Offset(.5f, .5f) * density, Size(long + density, 4 * density), CornerRadius(2 * density))
    drawRoundRect(Color(0xfff3ecd8), at, Size(long, 3 * density), CornerRadius(1.5f * density))
}

private val RULE = listOf(
    0f to 1.1f, 40f to .9f, 96f to 1.3f, 150f to 1f, 212f to 1.2f, 268f to .8f, 346f to 1.1f, 346f to 1.9f, 300f to 1.7f, 240f to 2f, 180f to 1.8f, 120f to 2.1f, 60f to 1.7f, 0f to 1.9f,
)
