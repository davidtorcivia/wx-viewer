package zone.disinfo.wx.ui.city

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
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
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A finger's breadth. */
internal const val FINGER = 48f

/** The names of the places, and the signs for search and settings, in one ink that [Modifier.inked] gives. */
@Composable
internal fun PlacesRow(lie: PageLie, doors: PageDoors, inked: Modifier) {
    val density = LocalDensity.current
    val line = 22 * lie.letters
    val high = max(FINGER, line)
    // Every name has half of the way to the next one, so that a finger finds it.
    val half = lie.nameGap / 2
    val before = lie.left - half
    Row(Modifier.offset(y = (lie.names + line / 2 - high / 2).dp).width(lie.room.dp).requiredHeight(high.dp).then(inked), verticalAlignment = Alignment.CenterVertically) {
        val scroll = rememberScrollState()
        val names = Modifier.weight(1f)
        Pulled { Row(
            names.fillMaxHeight().fading({ scroll.canScrollBackward }, { scroll.canScrollForward }, 26 * density.density)
                .horizontalScroll(scroll, enabled = scroll.maxValue > 0).padding(start = before.dp),
        ) {
            for (place in doors.places) {
                val here = place.id == doors.here.id
                var at by remember { mutableStateOf<Rect?>(null) }
                // As far as it must to be seen; a name that is broader than all the room begins where the room begins.
                if (here) LaunchedEffect(place.id) {
                    val name = snapshotFlow { at }.filterNotNull().first()
                    scroll.animateScrollTo(min(max(scroll.value.toFloat(), name.right + before * density.density - scroll.viewportSize), name.left).roundToInt())
                }
                Box(
                    Modifier.onPlaced { at = Rect(it.positionInParent(), it.size.toSize()) }.selectable(here, remember { MutableInteractionSource() }, null, role = Role.Tab) { doors.onPlace(place) }
                        .fillMaxHeight().widthIn(min = FINGER.dp).padding(horizontal = half.dp),
                    Alignment.CenterStart,
                ) { Seated(pageName(place), lie, if (here) Face.HERE else Face.PLACE, line) }
            }
        } }
        // The signs stand 22 dp wide; between them, too, the way is shared.
        val between = max(lie.signGap / 2, 11f)
        Sign("Find a place", "find_place", max(FINGER, 22 + 2 * between), between, doors.onSearch) {
            drawCircle(Color.Black, 6.3f, Offset(9.5f, 9.5f), style = Stroke(1.6f))
            stroke(14.3f, 14.3f, 19.5f, 19.5f)
        }
        Sign("Settings", "settings", between + 22 + lie.left, lie.left, doors.onSettings) {
            stroke(2f, 7f, 12.6f, 7f)
            stroke(18.6f, 7f, 20f, 7f)
            drawCircle(Color.Black, 2.8f, Offset(15.6f, 7f), style = Stroke(1.6f))
            stroke(2f, 15f, 3.4f, 15f)
            stroke(9.4f, 15f, 20f, 15f)
            drawCircle(Color.Black, 2.8f, Offset(6.4f, 15f), style = Stroke(1.6f))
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

/** A drawn sign in the last 22 dp but [after] of a place [broad] dp wide; [draw] draws on a sheet of 22 x 22. */
@Composable
private fun Sign(name: String, tag: String, broad: Float, after: Float, onClick: () -> Unit, draw: DrawScope.() -> Unit) {
    Box(
        Modifier.width(broad.dp).height(FINGER.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick).testTag(tag).semantics { contentDescription = name },
        Alignment.CenterEnd,
    ) {
        Canvas(Modifier.padding(end = after.dp).size(22.dp)) { scale(density, density, Offset.Zero, draw) }
    }
}

/**
 * Date and headline of [stop] and its small [line], and in place of the date what must be said just now. They say nothing to screen readers: the page says it all as one sentence.
 * [flies]: nobody could read them.
 */
@Composable
internal fun Words(lie: PageLie, stop: PageStop, line: String?, flies: Boolean, moving: Boolean, inked: (Float) -> Modifier) {
    val density = LocalDensity.current
    val seen = remember { Animatable(1f) }
    LaunchedEffect(flies) { if (flies) seen.snapTo(0f) else if (moving) seen.animateTo(1f, tween(160)) else seen.snapTo(1f) }
    Column(Modifier.offset(y = lie.date.dp).width(lie.room.dp).padding(horizontal = lie.left.dp).clearAndSetSemantics {}) {
        Box(Modifier.fillMaxWidth().height((lie.headline - lie.date).dp).then(inked(lie.date + 8.5f * lie.letters))) {
            stop.date?.let { BasicText(it, Modifier.lines(17 * lie.letters, PageLie.WORDS_SEAT * Face.DATE.size * lie.letters), lie.style(density, Face.DATE, 17 * lie.letters), softWrap = false) }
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
internal fun Says(lie: PageLie, top: Float, says: String, link: String?, label: String, inked: (Float) -> Modifier, onClick: (() -> Unit)?) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(0)
    val line = 17 * lie.letters
    val high = max(FINGER, line)
    val (size, isWhole) = remember(lie, says, link, density) {
        val full = Face.DATE.size * lie.letters
        fun fits(vararg all: String) = (lie.room - 2 * lie.left - (all.size - 1) * LINK_GAP) / (all.sumOf { measurer.measure(it, lie.style(density, Face.DATE, line, full), softWrap = false, maxLines = 1).size.width } / density.density)
        val both = if (link == null) 0f else fits(says, link)
        if (both >= .9f) full * min(1f, both) to true else full * fits(says).coerceIn(.6f, 1f) to false
    }
    Row(
        Modifier.offset(y = (top + line / 2 - high / 2).dp).height(high.dp).then(inked(top + line / 2)).semantics { liveRegion = LiveRegionMode.Polite }
            .then(if (onClick == null) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, null, onClickLabel = label, role = Role.Button, onClick = onClick)).padding(horizontal = lie.left.dp),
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
