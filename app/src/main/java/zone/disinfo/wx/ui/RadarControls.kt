package zone.disinfo.wx.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Translucent paper, with a hairline that also separates it from dark satellite imagery. */
@Composable
internal fun Modifier.radarSurface(shape: Shape = RoundedCornerShape(20.dp)): Modifier {
    val colors = MaterialTheme.colorScheme
    return clip(shape).background(colors.surface.copy(alpha = .80f), shape)
        .border(1.dp, colors.outlineVariant, shape)
}

@Composable
internal fun RadarIcon(
    image: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    Box(modifier.size(48.dp).clip(CircleShape)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Icon(image, null, Modifier.size(20.dp), tint = color)
    }
}

/** Appears only while the place is off the middle of the map. */
@Composable
internal fun RadarRecenter(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(modifier.radarSurface(CircleShape).heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(start = 12.dp, end = 16.dp).testTag("radar_recenter"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Rounded.Place, null, Modifier.size(18.dp), tint = ink)
        WebText(label, 13f, 84f, 600, Modifier.weight(1f, fill = false), ink, lineHeight = 16f, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
    }
}

/** [badge] and [detail] sit beside the time: what the frame is, and whether the picture is saved. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RadarTransport(
    playing: Boolean,
    enabled: Boolean,
    compact: Boolean,
    stamp: String,
    badge: String,
    loading: Boolean,
    speed: String,
    range: String,
    fraction: () -> Float,
    onPlay: () -> Unit,
    onSpeed: () -> Unit,
    onRange: () -> Unit,
    onScrub: (Float) -> Unit,
    modifier: Modifier = Modifier,
    timeline: RadarTimeline? = null,
    detail: String = "",
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val status = listOf(badge, detail).filter { it.isNotBlank() }
    // The slider keeps half a thumb clear at each end; everything else lines up with its rail.
    val railInset = 7.dp
    val frame = (listOf(stamp) + status.map { it.lowercase() }).joinToString(", ")
    @Composable
    fun header(stampSize: Float, stampModifier: Modifier) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = railInset), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            WebText(stamp, stampSize, 76f, 700, stampModifier.padding(end = 10.dp), ink,
                lineHeight = stampSize * 1.3f, maxLines = 2)
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loading && !compact) CircularProgressIndicator(Modifier.size(10.dp)
                    .testTag("radar_frame_loading")
                    .semantics { contentDescription = "Loading selected radar frame" },
                    color = muted, strokeWidth = 1.25.dp)
                status.forEach { RadarBadge(it) }
            }
        }
    }
    if (compact) {
        Row(modifier.radarSurface(RoundedCornerShape(24.dp)).padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RadarPlaybackButton(playing, enabled, onPlay)
            Column(Modifier.weight(1f)) {
                header(14f, Modifier)
                RadarScrubber(fraction, enabled, onScrub, compact = true, timeline = timeline, state = frame)
            }
            RadarPill(range, "Time range", onRange)
        }
    } else {
        Column(modifier.radarSurface(RoundedCornerShape(24.dp))
            .padding(start = 9.dp, end = 9.dp, top = 12.dp, bottom = 6.dp)
            .testTag("radar_transport")) {
            header(17f, Modifier.testTag("radar_frame_stamp"))
            RadarScrubber(fraction, enabled, onScrub, timeline = timeline, state = frame)
            // Independent anchors keep the playback axis exactly at the map's center,
            // regardless of the unequal labels at either side. The outward offset puts the
            // pill text, not its touch target, in line with the rail.
            Box(Modifier.fillMaxWidth().padding(horizontal = railInset).heightIn(min = 48.dp)) {
                RadarPill(speed, "Animation speed", onSpeed,
                    Modifier.align(Alignment.CenterStart).offset(x = (-10).dp), emphasizeMultiplier = true)
                RadarPlaybackButton(playing, enabled, onPlay,
                    Modifier.align(Alignment.Center).testTag("radar_playback"))
                RadarPill(range, "Time range", onRange,
                    Modifier.align(Alignment.CenterEnd).offset(x = 10.dp))
            }
        }
    }
}

/**
 * Anybody draws × and + unusually small. The text itself is unchanged, for accessibility and
 * UI automation, but that single glyph gets a full-size face.
 */
private fun legibleSign(text: String, sign: Char, size: TextUnit): AnnotatedString = buildAnnotatedString {
    append(text)
    val at = text.indexOf(sign)
    if (at >= 0) addStyle(SpanStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium,
        fontSize = size), at, at + 1)
}

/** The word carries a sample of the rail it belongs to, so the rail needs no separate key. */
@Composable
private fun RadarBadge(text: String) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val forecast = text.startsWith("FORECAST")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (forecast || text == "OBSERVED") Canvas(Modifier.size(16.dp, 3.dp)) {
            radarRail(0f, size.width, color, forecast)
        }
        Text(legibleSign(text, '+', 11.sp), color = color, style = webTextStyle(11f, 80f, 600, 14f, .3f))
    }
}

/** Observed stretches are solid and forecast ones dashed. */
private fun DrawScope.radarRail(from: Float, to: Float, color: Color, forecast: Boolean) {
    if (to <= from) return
    val y = size.height / 2
    drawLine(color, Offset(from, y), Offset(to, y), 2.5.dp.toPx(),
        pathEffect = if (forecast) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null)
}

@Composable
private fun RadarPlaybackButton(
    playing: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = MaterialTheme.colorScheme.surface
    Box(modifier.size(48.dp).clip(CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics {
            contentDescription = if (playing && enabled) "Pause animation" else "Play animation"
            stateDescription = if (!enabled) "No animation available" else if (playing) "Playing" else "Paused"
        }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(40.dp)) {
            drawCircle(ink.copy(alpha = if (enabled) .94f else .32f))
            // Keep the ink disk small while the enclosing button retains a 48 dp target.
            val inset = size.width / 4
            val glyph = size.width / 2
            if (playing && enabled) {
                val bar = glyph * .21f
                val gap = glyph * .19f
                val left = (size.width - bar * 2 - gap) / 2
                for (x in listOf(left, left + bar + gap)) {
                    drawRoundRect(paper, Offset(x, inset + glyph * .12f),
                        Size(bar, glyph * .76f), CornerRadius(1.dp.toPx()))
                }
            } else {
                // The triangle's visual centroid, not its bounding box, sits on the axis.
                val triangle = Path().apply {
                    moveTo(inset + glyph * .28f, inset + glyph * .12f)
                    lineTo(inset + glyph * .88f, inset + glyph * .50f)
                    lineTo(inset + glyph * .28f, inset + glyph * .88f)
                    close()
                }
                drawPath(triangle, paper)
            }
        }
    }
}

@Composable
private fun RadarPill(label: String, description: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, emphasizeMultiplier: Boolean = false) {
    val text = remember(label, emphasizeMultiplier) {
        if (emphasizeMultiplier) legibleSign(label, '×', 18.sp) else AnnotatedString(label)
    }
    Row(modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape)
        .clickable(role = Role.Button, onClickLabel = "Change", onClick = onClick)
        .semantics { contentDescription = description; stateDescription = label }
        .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) {
        Text(text, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false,
            style = webTextStyle(14f, 76f, 650, 22f))
        Icon(Icons.Rounded.UnfoldMore, null, Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RadarScrubber(value: () -> Float, enabled: Boolean, onValue: (Float) -> Unit,
    compact: Boolean = false, timeline: RadarTimeline? = null, state: String? = null) {
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val paper = MaterialTheme.colorScheme.surface
    val measurer = rememberTextMeasurer()
    val timeStyle = webTextStyle(11f, 76f, 500, 14f)
    val nowStyle = webTextStyle(11f, 76f, 750, 14f)
    val density = LocalDensity.current
    var trackWidth by remember { mutableIntStateOf(0) }
    val currentTimeline by rememberUpdatedState(timeline)
    val currentOnValue by rememberUpdatedState(onValue)
    val progress = value().coerceIn(0f, 1f)
    // The labels hang from the rail inside the slider's own target, so touching "Now" seeks there.
    val labelTop = 9.dp
    val overhang = with(density) { (labelTop + 15.sp.toDp() - 24.dp).coerceAtLeast(0.dp) }
    // Use Material's proven press/drag arbitration and native slider accessibility while
    // retaining our small ink rail and thumb. It shares touch dispatch with the native map.
    Slider(
        value = progress,
        onValueChange = {
            val now = currentTimeline?.now
            val near = now != null && abs(it - now) * trackWidth <= with(density) { 8.dp.toPx() }
            currentOnValue(if (near) now!! else it.coerceIn(0f, 1f))
        },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth()
            .padding(bottom = if (timeline == null) 0.dp else overhang)
            .height(if (compact && timeline == null) 24.dp else 48.dp)
            .testTag("radar_scrubber")
            .semantics {
                contentDescription = "Radar frame time"
                stateDescription = state ?: "${(progress * 100).toInt()} percent"
            },
        thumb = {
            Canvas(Modifier.size(14.dp).testTag("radar_slider_thumb")) {
                drawCircle(paper, 7.dp.toPx())
                drawCircle(ink.copy(alpha = if (enabled) .96f else .32f), 5.dp.toPx())
            }
        },
        track = {
            Canvas(Modifier.fillMaxWidth().height(3.dp).onSizeChanged { trackWidth = it.width }
                .testTag("radar_slider_track")) {
                val fade = if (enabled) 1f else .5f
                val split = (timeline?.observedEnd ?: 1f) * size.width
                radarRail(0f, split, ink.copy(alpha = .8f * fade), forecast = false)
                radarRail(split, size.width, muted.copy(alpha = fade), forecast = true)
                if (timeline == null) return@Canvas
                val top = size.height / 2 + labelTop.toPx()
                val gap = 8.dp.toPx()
                val start = measurer.measure(timeline.start, timeStyle)
                val end = measurer.measure(timeline.end, timeStyle)
                var clearFrom = 0f
                var clearTo = size.width
                timeline.now?.let {
                    val x = it * size.width
                    val now = measurer.measure("Now", nowStyle)
                    val left = (x - now.size.width / 2f).coerceIn(0f, size.width - now.size.width)
                    drawLine(ink, Offset(x, size.height / 2 - 7.dp.toPx()), Offset(x, top), 1.5.dp.toPx())
                    drawText(now, ink, Offset(left, top))
                    clearTo = left - gap
                    clearFrom = left + now.size.width + gap
                }
                if (start.size.width <= clearTo) {
                    drawText(start, muted, Offset(0f, top))
                    if (timeline.now == null) clearFrom = start.size.width + gap
                }
                if (size.width - end.size.width >= clearFrom)
                    drawText(end, muted, Offset(size.width - end.size.width, top))
            }
        },
    )
}

@Composable
internal fun RadarDistanceScale(label: String, width: Float, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val halo = MaterialTheme.colorScheme.surface.copy(alpha = .95f)
    val haloBlur = with(LocalDensity.current) { 2.dp.toPx() }
    // Only the glyph/rule gets a halo for satellite legibility. There is no card behind it.
    Column(modifier.padding(horizontal = 2.dp, vertical = 3.dp)
        .testTag("radar_distance_scale"), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = ink,
            style = webTextStyle(12f, 76f, 600, 15f).copy(shadow = Shadow(halo, Offset.Zero, haloBlur)))
        Canvas(Modifier.width(width.coerceIn(28f, 96f).dp).height(6.dp)) {
            val inset = 1.5.dp.toPx()
            val left = 0f
            val right = size.width
            val top = inset
            val bottom = size.height - inset
            for ((color, weight) in listOf(halo to 3.dp.toPx(), ink.copy(alpha = .85f) to 1.dp.toPx())) {
                drawLine(color, Offset(left, bottom), Offset(right, bottom), weight, StrokeCap.Round)
                drawLine(color, Offset(left, top), Offset(left, bottom), weight, StrokeCap.Round)
                drawLine(color, Offset(right, top), Offset(right, bottom), weight, StrokeCap.Round)
            }
        }
    }
}

/** Keep labels on their values, thinning crowded interior ticks instead of squeezing the ink. */
@Composable
internal fun RadarLegendTicks(ticks: List<Pair<Float, String>>, compact: Boolean) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val style = webTextStyle(11f, 76f, 500, 13f)
    Layout(content = {
        ticks.forEachIndexed { index, (_, label) ->
            Text(label, style = style, color = muted, maxLines = 1,
                modifier = Modifier.testTag("radar_legend_tick_$index"))
        }
    }, modifier = Modifier.fillMaxWidth().heightIn(min = if (compact) 12.dp else 15.dp)
        .testTag("radar_legend_ticks")) { measurables, constraints ->
        val labels = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val height = maxOf(constraints.minHeight, labels.maxOfOrNull { it.height } ?: 0)
        // A fixed two-pixel gap all but disappears on high-density/large-font screens.
        // Keep at least 6 dp of paper, scaling the separation with the actual type size.
        val gap = maxOf(6.dp.roundToPx(), (style.fontSize.toPx() * .45f).toInt())
        val positions = labels.mapIndexed { index, label ->
            (ticks[index].first * constraints.maxWidth - label.width / 2).toInt()
                .coerceIn(0, (constraints.maxWidth - label.width).coerceAtLeast(0))
        }
        layout(constraints.maxWidth, height) {
            if (labels.isNotEmpty()) {
                // Reserve the first and last reference values before optional interior ticks.
                // Starting at the first label also preserves an anchor clamped to x = 0.
                labels.first().placeRelative(positions.first(), 0)
                var previousRight = positions.first() + labels.first().width
                val last = labels.lastIndex
                if (last > 0 && positions[last] >= previousRight + gap) {
                    for (index in 1 until last) {
                        val x = positions[index]
                        val right = x + labels[index].width
                        if (x >= previousRight + gap && right + gap <= positions[last]) {
                            labels[index].placeRelative(x, 0)
                            previousRight = right
                        }
                    }
                    labels[last].placeRelative(positions[last], 0)
                }
            }
        }
    }
}
