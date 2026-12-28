package zone.disinfo.wx.ui.city

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A finger's breadth. */
internal const val FINGER = 48f

/** What is touched most is higher than a finger. */
internal const val TAP = 56f

/**
 * The name of the place, which opens all places, and the sign for settings, in one ink that [Modifier.inked] gives. Two things and no more: each is found without looking.
 */
@Composable
internal fun PlacesRow(lie: PageLie, doors: PageDoors, inked: Modifier) {
    val line = 22 * lie.letters
    Row(Modifier.offset(y = (lie.names + line / 2 - lie.tap / 2).dp).width(lie.room.dp).requiredHeight(lie.tap.dp).then(inked), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Your places", role = Role.Button, onClick = doors.onSearch).testTag("find_place").padding(start = lie.left.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                pageName(doors.here), Modifier.weight(1f, fill = false).lines(line, PageLie.SEAT * Face.TOP.size * lie.letters), lie.style(LocalDensity.current, Face.TOP, line).copy(Color.Black), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Canvas(Modifier.padding(start = 8.dp, end = 12.dp).size((11 * lie.letters).dp)) {
                val d = size.width / 11
                drawLine(Color.Black, Offset(1.2f * d, 4.2f * d), Offset(5.5f * d, 8.4f * d), 1.7f * d, StrokeCap.Round)
                drawLine(Color.Black, Offset(5.5f * d, 8.4f * d), Offset(9.8f * d, 4.2f * d), 1.7f * d, StrokeCap.Round)
            }
        }
        Sign("Settings", "settings", 20 + 24 + lie.left, lie.left, lie.tap, doors.onSettings) {
            stroke(2f, 7f, 12.6f, 7f)
            stroke(18.6f, 7f, 20f, 7f)
            drawCircle(Color.Black, 2.8f, Offset(15.6f, 7f), style = Stroke(1.6f))
            stroke(2f, 15f, 3.4f, 15f)
            stroke(9.4f, 15f, 20f, 15f)
            drawCircle(Color.Black, 2.8f, Offset(6.4f, 15f), style = Stroke(1.6f))
        }
    }
}

/** "Details", at the end of the line of the date. Its place for a finger begins under that of the names. */
@Composable
internal fun DetailsDoor(lie: PageLie, inked: Modifier, onClick: () -> Unit) {
    val letters = lie.doorLetters
    val middle = lie.date + 8.5f * lie.letters
    val top = lie.doorTop
    Box(
        Modifier.offset((lie.room - lie.door).dp, top.dp).size(lie.door.dp, FINGER.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick).testTag("tab_details"),
    ) {
        Row(Modifier.fillMaxWidth().offset(y = (middle - top - 10 * letters).dp).height((20 * letters).dp).then(inked).padding(end = lie.left.dp), Arrangement.End, Alignment.CenterVertically) {
            Seated(PageLie.DETAILS, lie, Face.LINK, 20 * letters, size = Face.LINK.size * letters)
            Canvas(Modifier.padding(start = 6.dp).size((10 * letters).dp)) {
                val d = size.width / 10
                drawLine(Color.Black, Offset(1.2f * d, 7f * d), Offset(5 * d, 3.2f * d), 1.5f * d, StrokeCap.Round)
                drawLine(Color.Black, Offset(5 * d, 3.2f * d), Offset(8.8f * d, 7f * d), 1.5f * d, StrokeCap.Round)
            }
        }
    }
}

/** One line of letters that share a baseline with others of another size. */
@Composable
internal fun Seated(text: String, lie: PageLie, face: Face, line: Float, modifier: Modifier = Modifier, size: Float = face.size * lie.letters, colour: Color = Color.Black) =
    BasicText(text, modifier.lines(line, PageLie.SEAT * size), lie.style(LocalDensity.current, face, line, size).copy(colour), softWrap = false)

/**
 * Lays text in lines [line] dp high whose baselines run [seat] dp under their middles, as the web page has them. Android itself gives a line at least the height that the letters ask for,
 * and Texturina asks for more than its lines have.
 */
internal fun Modifier.lines(line: Float, seat: Float): Modifier = layout { measurable, constraints ->
    val text = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    val first = text[FirstBaseline]
    layout(text.width, text[LastBaseline] - first + (line * density).roundToInt()) { text.place(0, ((line / 2 + seat) * density).roundToInt() - first) }
}

private fun DrawScope.stroke(x: Float, y: Float, toX: Float, toY: Float) = drawLine(Color.Black, Offset(x, y), Offset(toX, toY), 1.6f, StrokeCap.Round)

/** A drawn sign in the last 24 dp but [after] of a place [broad] dp wide and [high] dp high; [draw] draws on a sheet of 22 x 22. */
@Composable
private fun Sign(name: String, tag: String, broad: Float, after: Float, high: Float, onClick: () -> Unit, draw: DrawScope.() -> Unit) {
    Box(
        Modifier.width(broad.dp).height(high.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick).testTag(tag).semantics { contentDescription = name },
        Alignment.CenterEnd,
    ) {
        Canvas(Modifier.padding(end = after.dp).size(24.dp)) { scale(density * 24 / 22, density * 24 / 22, Offset.Zero, draw) }
    }
}

/**
 * Date, unless something else [isSaid] in its place, and headline of [stop] and its small [line], and in place of the date what must be said just now. They say nothing to screen readers: the page says it all as one sentence.
 * [flies]: nobody could read them.
 */
@Composable
internal fun Words(lie: PageLie, stop: PageStop, line: String?, isSaid: Boolean, flies: Boolean, moving: Boolean, inked: (Float) -> Modifier) {
    val density = LocalDensity.current
    val seen = remember { Animatable(1f) }
    LaunchedEffect(flies) { if (flies) seen.snapTo(0f) else if (moving) seen.animateTo(1f, tween(160)) else seen.snapTo(1f) }
    Column(Modifier.offset(y = lie.date.dp).width(lie.room.dp).padding(horizontal = lie.left.dp).clearAndSetSemantics {}) {
        Box(Modifier.fillMaxWidth().height((lie.headline - lie.date).dp).then(inked(lie.date + 8.5f * lie.letters))) {
            stop.date?.takeIf { !isSaid }?.let {
                val measurer = rememberTextMeasurer(8)
                val full = Face.DATE.size * lie.letters
                // Never into the word of Details.
                val size = remember(it, lie, density) { full * min(1f, lie.dateRoom * density.density / measurer.measure(it, lie.style(density, Face.DATE, 17 * lie.letters), softWrap = false, maxLines = 1).size.width) }
                BasicText(it, Modifier.lines(17 * lie.letters, PageLie.WORDS_SEAT * size), lie.style(density, Face.DATE, 17 * lie.letters, size), softWrap = false)
            }
        }
        Column(Modifier.graphicsLayer { alpha = seen.value }) {
            // Room for two lines, also where one is enough.
            Box(Modifier.fillMaxWidth().heightIn(min = (2 * lie.leadLine).dp).then(inked(lie.headline + lie.leadLine))) {
                BasicText(stop.headline.joinToString("\n", transform = PageLie::glued), Modifier.lines(lie.leadLine, PageLie.WORDS_SEAT * lie.leadSize), lie.leadStyle(density))
            }
            if (lie.hasLine && line != null) BasicText(PageLie.glued(line), Modifier.padding(top = lie.lineAir.dp).then(inked(lie.headline + 2 * lie.leadLine + lie.lineAir + 10 * lie.letters)).widthIn(max = lie.lineRoom.dp).lines(20 * lie.letters, PageLie.WORDS_SEAT * Face.LINE.size * lie.letters), lie.style(density, Face.LINE, 20 * lie.letters))
        }
    }
}

/**
 * One line whose upper edge is at [top]: in place of the date, which Now does not need, the warning that is in force or what is wrong with the forecast; and where there are both, the second
 * in place of the small line. Never cut: rather without the word of its [link], which it then is itself, and a little smaller.
 */
@Composable
internal fun Says(lie: PageLie, top: Float, room: Float, says: String, link: String?, label: String, inked: (Float) -> Modifier, onClick: (() -> Unit)?) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(0)
    val line = 17 * lie.letters
    val high = max(FINGER, line)
    val (size, isWhole) = remember(lie, room, says, link, density) {
        val full = Face.DATE.size * lie.letters
        fun fits(vararg all: String) = (room - (all.size - 1) * LINK_GAP) / (all.sumOf { measurer.measure(it, lie.style(density, Face.DATE, line, full), softWrap = false, maxLines = 1).size.width } / density.density)
        val both = if (link == null) 0f else fits(says, link)
        if (both >= .9f) full * min(1f, both) to true else full * (fits(says) * SMALLER).coerceIn(.6f, 1f) to false
    }
    Row(
        Modifier.offset(y = (top + line / 2 - high / 2).dp).height(high.dp).then(inked(top + line / 2)).semantics { liveRegion = LiveRegionMode.Polite }
            .then(if (onClick == null) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, null, onClickLabel = label, role = Role.Button, onClick = onClick)).padding(start = lie.left.dp).widthIn(max = room.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val style = lie.style(density, Face.DATE, line, size)
        val seat = PageLie.WORDS_SEAT * size
        val under = style.copy(textDecoration = TextDecoration.Underline)
        BasicText(says, Modifier.weight(1f, fill = false).lines(line, seat), if (link != null && !isWhole) under else style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (link != null && isWhole) BasicText(link, Modifier.padding(start = LINK_GAP.dp).lines(line, seat), under, softWrap = false)
    }
}

private const val LINK_GAP = 14f

/** Small letters are a little broader for their size than those that were measured. */
private const val SMALLER = .94f
