package zone.disinfo.wx.map.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import zone.disinfo.wx.R
import zone.disinfo.wx.map.words.PlaceClock

internal object Survey {
    val ink = Color(0xff1b1a18)
    val soft = Color(0xff4a423a)
    val red = Color(0xffa3122a)
    val paper = Color(0xfff4eddc)
    val roman =
        FontFamily(
            Font(R.font.old_standard, FontWeight.Normal),
            Font(R.font.old_standard_italic, FontWeight.Normal, FontStyle.Italic),
        )
}

/** A word that does something, lettered on the map like any other. */
@Composable
internal fun MapWord(
    text: String,
    says: String,
    modifier: Modifier = Modifier,
    size: Float = 19f,
    italic: Boolean = false,
    onClick: () -> Unit,
) {
    val density = LocalDensity.current
    Box(
        modifier.defaultMinSize(48.dp, 48.dp)
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            Modifier.clearAndSetSemantics {},
            style =
                TextStyle(
                    color = Survey.ink,
                    fontFamily = Survey.roman,
                    fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                    fontSize = with(density) { (size * minOf(fontScale, 1.6f)).dp.toSp() },
                    lineHeight = with(density) { (size * minOf(fontScale, 1.6f)).dp.toSp() } * 1.15f,
                    textAlign = TextAlign.Center,
                ),
        )
    }
}

/**
 * The one instrument of the map: a thin line from two hours ago to an hour ahead. What the radar
 * saw is drawn through, what is told from it is dotted.
 */
@Composable
internal fun TimeScale(
    clock: MapClock,
    span: MapSpan,
    at: PlaceClock,
    onPlay: () -> Unit,
    onSeek: (Double) -> Unit,
    modifier: Modifier = Modifier,
    end: @Composable () -> Unit = {},
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MapWord(
            if (clock.playing) "Pause" else "Play",
            if (clock.playing) "Pause the rain" else "Play the rain from two hours ago to an hour ahead",
            // Neither word may push the line aside.
            Modifier.testTag("map_play").defaultMinSize(minWidth = 64.dp),
            onClick = onPlay,
        )
        Line(clock, span, at, onSeek, Modifier.weight(1f))
        end()
    }
}

@Composable
private fun Line(clock: MapClock, span: MapSpan, at: PlaceClock, onSeek: (Double) -> Unit, modifier: Modifier) {
    val density = LocalDensity.current
    val small = with(density) { (13.5f * minOf(fontScale, 1.6f)).dp.toSp() }
    val measurer = rememberTextMeasurer()
    val seek by rememberUpdatedState(onSeek)
    val now by rememberUpdatedState(span)
    // Whole minutes for the ear: the scale itself moves with every picture.
    val minute by remember(clock) { derivedStateOf { Math.floorDiv(clock.shown.toLong(), 60L) * 60 } }
    val said =
        when {
            clock.live && span.fresh -> "Now"
            clock.live && span.scan != null ->
                "Radar at ${at.full(span.scan.toLong() * 1000)}, ${((span.now - span.scan) / 60).toInt()} minutes old"
            clock.live -> "Now, no radar"
            span.scan != null && minute > span.scan -> "${at.full(minute * 1000)}, forecast"
            else -> "${at.full(minute * 1000)}, radar"
        }
    fun time(x: Float, width: Int, inset: Float) =
        now.from + ((x - inset) / (width - 2 * inset)).coerceIn(0f, 1f) * (now.end - now.from)
    Canvas(
        modifier.height(maxOf(56.dp, with(density) { small.toDp() * 3.8f }))
            .testTag("map_time")
            .semantics {
                contentDescription = "Time of the map"
                stateDescription = said
                progressBarRangeInfo =
                    ProgressBarRangeInfo(
                        ((minute - span.from) / (span.end - span.from)).toFloat().coerceIn(0f, 1f),
                        0f..1f,
                        17,
                    )
                setProgress { to ->
                    seek(span.from + to.coerceIn(0f, 1f) * (span.end - span.from))
                    true
                }
            }
            .pointerInput(clock) {
                val inset = INSET.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    seek(time(down.position.x, size.width, inset))
                    horizontalDrag(down.id) {
                        it.consume()
                        seek(time(it.position.x, size.width, inset))
                    }
                }
            }
    ) {
        line(clock, span, at, measurer, TextStyle(color = Survey.soft, fontFamily = Survey.roman, fontSize = small))
    }
}

private val INSET = 14.dp

private fun DrawScope.line(clock: MapClock, span: MapSpan, at: PlaceClock, measurer: TextMeasurer, style: TextStyle) {
    val inset = INSET.toPx()
    fun x(t: Double) = inset + ((t - span.from) / (span.end - span.from)).toFloat() * (size.width - 2 * inset)
    val y = size.height * .5f
    val seen = span.scan ?: span.now
    fun stroke(from: Double, to: Double, alpha: Float, told: Boolean) {
        if (to <= from) return
        drawLine(
            Survey.ink, Offset(x(from), y), Offset(x(to), y), 1.3.dp.toPx(),
            if (told) StrokeCap.Round else StrokeCap.Butt,
            if (told) PathEffect.dashPathEffect(floatArrayOf(.1.dp.toPx(), 4.dp.toPx())) else null, alpha,
        )
    }
    // Not here yet: a hair. Seen: drawn through. Told: dotted. Beyond that nothing is known, and nothing is drawn.
    stroke(span.from, span.first, .3f, false)
    stroke(span.first, minOf(seen, span.until), 1f, false)
    stroke(maxOf(seen, span.first), span.until, 1f, true)

    val nowX = x(span.now)
    val word = measurer.measure("now", style.copy(fontStyle = FontStyle.Italic, color = Survey.ink))
    val wordX = nowX - word.size.width / 2f
    drawText(word, topLeft = Offset(wordX, y - 9.dp.toPx() - word.size.height))
    drawLine(Survey.ink, Offset(nowX, y - 7.dp.toPx()), Offset(nowX, y + 7.dp.toPx()), 1.3.dp.toPx())
    if (span.tells) {
        val told = measurer.measure("forecast", style.copy(fontStyle = FontStyle.Italic))
        // Over the middle of the dotted part, for that is what it names.
        val from = ((x(seen) + x(span.until) - told.size.width) / 2).coerceIn(wordX + word.size.width + 6.dp.toPx(), maxOf(wordX + word.size.width + 6.dp.toPx(), size.width - told.size.width))
        if (from + told.size.width <= size.width) drawText(told, topLeft = Offset(from, y - 9.dp.toPx() - told.size.height))
    }

    // Ten minutes, half hours and hours of the place's own clock.
    var t = at.ceil((span.from * 1000).toLong(), 10)
    var free = -1e9f
    while (t / 1000.0 <= span.end) {
        val s = t / 1000.0
        val minute = at.at(t).minute
        val tall = if (minute == 0) 6f else if (minute == 30) 4f else 2.5f
        val beyond = s > span.until
        if (!beyond) drawLine(Survey.ink, Offset(x(s), y), Offset(x(s), y + tall.dp.toPx()), .9.dp.toPx())
        if (minute == 0) {
            val hour = measurer.measure(at.short(t), style)
            val left = (x(s) - hour.size.width / 2f).coerceIn(0f, size.width - hour.size.width)
            if (left > free) {
                drawText(hour, topLeft = Offset(left, y + 8.dp.toPx()))
                free = left + hour.size.width + 6.dp.toPx()
            }
        }
        t += 10 * PlaceClock.MINUTE
    }
    // The minute on the glass.
    val here = x(clock.shown.coerceIn(span.from, span.end))
    drawLine(Survey.red, Offset(here, y - 11.dp.toPx()), Offset(here, y + 11.dp.toPx()), 2.dp.toPx())
    drawCircle(Survey.red, 4.2.dp.toPx(), Offset(here, y))
}
