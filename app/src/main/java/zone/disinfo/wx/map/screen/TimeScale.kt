package zone.disinfo.wx.map.screen

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import zone.disinfo.wx.map.words.Halo
import zone.disinfo.wx.map.words.PlaceClock

/**
 * The one instrument of the map: a hairline from two hours ago to an hour ahead, with nothing written on it but the time
 * that is shown, over its knob. What the radar saw is drawn through, what is told from it is dotted, now has a tall mark.
 */
@Composable
internal fun TimeScale(
    clock: MapClock,
    span: MapSpan,
    at: PlaceClock,
    frame: MapFrame,
    layer: MapLayer,
    onPlay: () -> Unit,
    /** The minute under the finger, and whether the finger has only just come down on it. */
    onSeek: (Double, Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = remember(density, frame.timeSize) { with(density) { mapType(frame.timeSize, 640) } }
    val hand = Survey.now
    Canvas(Modifier.fillMaxSize()) { line(clock, span, at, frame, measurer, style, hand) }

    val seek by rememberUpdatedState(onSeek)
    val now by rememberUpdatedState(span)
    val place by rememberUpdatedState(frame)
    val view = LocalView.current
    // Whole minutes for the ear: the scale itself moves with every picture.
    val minute by remember(clock) { derivedStateOf { Math.floorDiv(clock.shown.toLong(), 60L) * 60 } }
    val said = MapSayings.spoken(clock.live, minute, span, at, if (layer == MapLayer.RAIN) "radar" else layer.said)
    fun time(x: Float) =
        now.from + ((x + place.scale.left - place.lineFrom) / (place.lineTo - place.lineFrom)).coerceIn(0f, 1f) * (now.end - now.from)
    MapSign(
        if (clock.playing) Signs.pause else Signs.play,
        if (clock.playing) "Pause the ${layer.said}" else "Play the ${layer.said}",
        frame.play,
        Modifier.testTag("map_play"),
        middle = frame.line - frame.play.top,
        onClick = onPlay,
    )
    Box(
        Modifier.at(frame.scale)
            .systemGestureExclusion()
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
                    seek(span.from + to.coerceIn(0f, 1f) * (span.end - span.from), false)
                    true
                }
            }
            .pointerInput(clock) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val firstT = time(down.position.x.toDp().value)
                    var lastStep = Math.floorDiv(firstT.toLong(), 300L)
                    var wasNow = abs(firstT - now.now) <= 300.0
                    seek(firstT, true)
                    horizontalDrag(down.id) {
                        it.consume()
                        val t = time(it.position.x.toDp().value)
                        val step = Math.floorDiv(t.toLong(), 300L)
                        val isNow = abs(t - now.now) <= 150.0
                        if ((isNow && !wasNow) || step != lastStep) {
                            lastStep = step
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        wasNow = isNow
                        seek(t, false)
                    }
                }
            }
    )
}

private fun DrawScope.line(clock: MapClock, span: MapSpan, at: PlaceClock, frame: MapFrame, measurer: TextMeasurer, style: TextStyle, hand: Survey) {
    val d = 1.dp.toPx()
    fun x(t: Double) = (frame.lineFrom + ((t - span.from) / (span.end - span.from)).toFloat() * (frame.lineTo - frame.lineFrom)) * d
    val y = frame.line * d
    val seen = span.scan ?: span.now
    // Not here yet: a hair. Seen: drawn through. Told: dotted. Beyond that nothing is known, and nothing is drawn.
    class Stretch(val from: Double, val to: Double, val alpha: Float, val told: Boolean)
    val stretches = listOf(
        Stretch(span.from, span.first, .45f, false),
        Stretch(span.first, minOf(seen, span.until), 1f, false),
        Stretch(maxOf(seen, span.first), span.until, 1f, true),
    ).filter { it.to > it.from }
    // Half hours of the place's own clock, and now.
    val marks = generateSequence(at.ceil((span.from * 1000).toLong(), 30)) { it + 30 * PlaceClock.MINUTE }
        .map { it / 1000.0 }.takeWhile { it <= span.until }
        // Two marks that touch look like one that was drawn badly: now is the one that counts.
        .filter { abs(x(it) - x(span.now)) > 3 * d }.map { it to 3f }.toList() + (span.now to 7f)

    val end = stretches.maxOfOrNull { it.to } ?: span.now
    if (hand.night) {
        val dye = Color(Halo.DYE)
        drawLine(dye, Offset(x(span.from), y), Offset(x(end), y), 4.2f * d, StrokeCap.Round, alpha = .58f)
        for ((t, tall) in marks)
            drawLine(dye, Offset(x(t), y - tall * d), Offset(x(t), y + tall * d), 4.2f * d, StrokeCap.Round, alpha = .58f)
    } else for ((wide, thick) in Halo.rims) {
        drawLine(hand.paper, Offset(x(span.from), y), Offset(x(end), y), (wide + 1) * d, StrokeCap.Round, alpha = thick)
        for ((t, tall) in marks)
            drawLine(hand.paper, Offset(x(t), y - tall * d), Offset(x(t), y + tall * d), (wide + 1) * d, StrokeCap.Round, alpha = thick)
    }
    for (s in stretches)
        drawLine(
            hand.ink, Offset(x(s.from), y), Offset(x(s.to), y), (if (s.told) 2.1f else 1.4f) * d,
            if (s.told) StrokeCap.Round else StrokeCap.Butt,
            if (s.told) PathEffect.dashPathEffect(floatArrayOf(.1f * d, 4.4f * d)) else null, s.alpha,
        )
    for ((t, tall) in marks)
        drawLine(hand.ink, Offset(x(t), y - tall * d), Offset(x(t), y + tall * d), (if (tall > 3) 1.6f else 1.1f) * d)

    // The minute on the glass, and its time over it.
    val here = x(clock.shown.coerceIn(span.from, span.end))
    if (hand.night) drawCircle(Color(Halo.DYE).copy(alpha = .62f), (MapFrame.KNOB + 2.0f) * d, Offset(here, y))
    else drawCircle(hand.paper, (MapFrame.KNOB + 1.8f) * d, Offset(here, y))
    drawCircle(hand.red, MapFrame.KNOB * d, Offset(here, y))
    if (span.scan == null) return
    val time = measurer.measure(MapSayings.time(clock.shown, span, at), style, softWrap = false, maxLines = 1)
    val left = frame.scale.left * d - 6 * d
    val right = maxOf(left, frame.scale.right * d - 14 * d - time.size.width)
    haloed(time, hand, Offset((here - time.size.width / 2f).coerceIn(left, right), frame.timeBase * d - time.firstBaseline))
}
