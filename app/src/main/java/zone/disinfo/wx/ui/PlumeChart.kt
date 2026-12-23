@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package zone.disinfo.wx.ui

import android.graphics.Canvas as AndroidCanvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*
import zone.disinfo.wx.R
import zone.disinfo.wx.data.*

@Composable
internal fun PlumeSegments(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(50)).background(Wx.colors.sunk).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        content = content,
    )
}

@Composable
internal fun PlumePill(
    label: String,
    selected: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    role: Role = Role.Button,
) {
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) Wx.colors.ink else Color.Transparent)
            .clickable(role = role, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        WebText(
            label,
            size = 13f,
            weight = 600,
            color = if (selected) Wx.colors.paper else Wx.colors.inkSoft,
            maxLines = 1,
        )
    }
}

@Composable
internal fun PlumeAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick,
        modifier.heightIn(min = 48.dp),
        enabled = enabled,
        shape = CircleShape,
        border = BorderStroke(1.dp, Wx.colors.edge),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Wx.colors.ink),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.padding(end = 8.dp).size(18.dp))
        WebText(label, size = 13f, weight = 600, color = LocalContentColor.current)
    }
}

/**
 * The chart's legend, with every line's value at [time]. Given [onToggle], a line's entry also
 * switches it on and off.
 */
@Composable
internal fun PlumeReadout(
    lines: List<PlumeLine>,
    data: EnsembleData,
    parameter: PlumeParameter,
    units: DisplayUnits,
    time: Long,
    band: Boolean,
    modifier: Modifier = Modifier,
    hidden: Set<String> = emptySet(),
    onToggle: ((String) -> Unit)? = null,
) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        lines.forEachIndexed { index, line ->
            val values = line.series.mapNotNull { ensembleInterpolate(it, time) }
            val value =
                if (values.isEmpty()) "--"
                else if (index == 0) parameter.text(values.single(), units)
                else parameter.span(values.min(), values.max(), units)
            val shown = line.key !in hidden
            PlumeReadoutItem(
                line.label,
                value,
                shown,
                index == 0,
                if (onToggle == null) Modifier
                else
                    Modifier.toggleable(shown, role = Role.Checkbox) { onToggle(line.key) }
                        .testTag("core_${parameter.api}_${line.key}"),
            ) {
                drawLine(
                    line.color,
                    Offset(0f, center.y),
                    Offset(size.width, center.y),
                    line.width.dp.toPx(),
                    if (line.dash == null) StrokeCap.Butt else StrokeCap.Round,
                    line.dash?.let {
                        PathEffect.dashPathEffect(FloatArray(it.size) { i -> it[i].dp.toPx() })
                    },
                    if (shown) 1f else .3f,
                )
            }
            val lo = ensembleInterpolate(data.mean, time) { it.p10 }
            val hi = ensembleInterpolate(data.mean, time) { it.p90 }
            if (index == 0 && band && lo != null && hi != null) {
                val fill =
                    if (parameter == PlumeParameter.TEMPERATURE)
                        Brush.horizontalGradient(listOf(temperatureColor(lo), temperatureColor(hi)))
                    else SolidColor(plumeColor(parameter, Wx.colors).copy(alpha = .28f))
                PlumeReadoutItem(
                    "Likely",
                    parameter.span(lo, hi, units),
                    shown,
                    false,
                    Modifier,
                ) {
                    drawRect(fill, alpha = if (shown) 1f else .3f)
                }
            }
        }
    }
}

@Composable
private fun PlumeReadoutItem(
    label: String,
    value: String,
    shown: Boolean,
    main: Boolean,
    modifier: Modifier,
    swatch: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit,
) {
    Column(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Canvas(Modifier.size(16.dp, 8.dp), swatch)
            WebText(label, 12f, 84f, 500, color = Wx.colors.inkSoft, lineHeight = 15f, maxLines = 1)
        }
        WebText(
            value,
            20f,
            60f,
            if (main) 800 else 600,
            color = if (shown) Wx.colors.ink else Wx.colors.inkSoft,
            lineHeight = 23f,
            maxLines = 1,
        )
    }
}

internal fun snapPlumeTime(time: Long) =
    (time.toDouble() / ENSEMBLE_HALF_HOUR).roundToLong() * ENSEMBLE_HALF_HOUR

internal fun plumeTime(time: Long, zone: String, pattern: String) =
    DateTimeFormatter.ofPattern(pattern, Locale.US)
        .withZone(chartZone(zone))
        .format(Instant.ofEpochMilli(time))

/** Chart text follows the system size up to the point where labels would crowd out the plot. */
internal fun plumeTextScale(fontScale: Float) = fontScale.coerceIn(1f, 1.5f)

private const val PLOT_RIGHT = 12f

/** Width of the value axis in dp, shared by the drawing, its touch handling and aligned strips. */
internal fun plumeAxisWidth(textScale: Float) = 46f * textScale

@Composable
internal fun EnsemblePlot(
    data: EnsembleData,
    parameter: PlumeParameter,
    units: DisplayUnits,
    zone: String,
    previous: List<PriorPlume>,
    cursor: Long?,
    onCursor: (Long) -> Unit,
    compact: Boolean = false,
    style: PlumePlotStyle = PlumePlotStyle(),
    onRelease: () -> Unit = {},
    modifier: Modifier = Modifier,
    featured: Boolean = false,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val textScale = plumeTextScale(LocalDensity.current.fontScale)
    val colors = Wx.colors
    val font =
        remember(context) {
            ResourcesCompat.getFont(context, R.font.anybody_variable) ?: Typeface.DEFAULT
        }
    val (first, last) = remember(data, compact, style.mode) { plumeTimeRange(data, compact, style.mode) }
    val selection = rememberUpdatedState(cursor)
    val selectCursor by rememberUpdatedState(onCursor)
    val releaseCursor by rememberUpdatedState(onRelease)
    val clockMinute = System.currentTimeMillis() / 60_000L
    fun timeAt(x: Float, width: Int): Long {
        val left = plumeAxisWidth(textScale) * density
        val fraction = (x - left) / (width - left - PLOT_RIGHT * density)
        return snapPlumeTime((first + fraction.coerceIn(0f, 1f).toDouble() * (last - first)).toLong())
            .coerceIn(first, last)
    }
    CachedNativeChart(
        modifier
            .fillMaxWidth()
            .height(if (compact) 210.dp else if (featured) 290.dp else 250.dp)
            .testTag("plume_chart_${parameter.api}")
            .semantics {
                fun hour(at: Long) = "${plumeTime(at, zone, "EEE")} ${units.hourText(at, zone)}"
                contentDescription =
                    "${parameter.title} ensemble plume. ${hour(first)} to ${hour(last)}."
                if (!compact)
                    stateDescription =
                        "${when(style.mode) {
                            "bands" -> "Bands"
                            "spaghetti" -> "Lines"
                            else -> "Both"
                        }} · ${(last-first)/ENSEMBLE_HOUR}-hour forecast horizon"
            }
            .pointerInput(first, last, density, textScale) {
                detectTapGestures(
                    onTap = { o ->
                        selectCursor(timeAt(o.x, size.width))
                        releaseCursor()
                    }
                )
            }
            .pointerInput(first, last, density, textScale) {
                var lastDispatched: Long? = null
                fun select(x: Float) {
                    val snapped = timeAt(x, size.width)
                    if (lastDispatched != snapped) {
                        lastDispatched = snapped
                        selectCursor(snapped)
                    }
                }
                detectHorizontalDragGestures(
                    onDragStart = { position ->
                        lastDispatched = null
                        select(position.x)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        select(change.position.x)
                    },
                    onDragEnd = {
                        lastDispatched = null
                        releaseCursor()
                    },
                    onDragCancel = {
                        lastDispatched = null
                        releaseCursor()
                    },
                )
            },
        data,
        parameter,
        units,
        zone,
        previous,
        compact,
        style,
        colors,
        font,
        clockMinute,
        density,
        textScale,
    ) { canvas, size ->
        val drawCursor =
            drawPlumeCanvas(
                canvas,
                size.width,
                size.height,
                density,
                data,
                parameter,
                units,
                zone,
                previous,
                compact,
                style,
                colors,
                font,
                textScale,
            )
        val drawOverlay: (AndroidCanvas) -> Unit = { target -> drawCursor(target, selection.value) }
        drawOverlay
    }
}

/** Bands stop with the range they draw; line views run as far as the longest line. */
internal fun plumeTimeRange(data: EnsembleData, compact: Boolean, mode: String): Pair<Long, Long> {
    val points =
        data.mean.takeIf { (compact || mode == "bands") && it.isNotEmpty() }
            ?: data.series.values.flatten()
    val first = points.minOf { it.timeMillis }
    return first to points.maxOf { it.timeMillis }.coerceAtLeast(first + 1)
}

/**
 * Draws the chart for the screen or the saved image, and returns how to draw the cursor over it.
 */
internal fun drawPlumeCanvas(
    canvas: AndroidCanvas,
    width: Float,
    height: Float,
    density: Float,
    data: EnsembleData,
    parameter: PlumeParameter,
    units: DisplayUnits,
    zone: String,
    previous: List<PriorPlume>,
    compact: Boolean,
    style: PlumePlotStyle,
    colors: WxColors,
    font: Typeface,
    textScale: Float = 1f,
): (AndroidCanvas, Long?) -> Unit {
    val save = canvas.save()
    canvas.scale(density, density)
    val h = height / density
    val l = plumeAxisWidth(textScale)
    val r = width / density - PLOT_RIGHT
    val t = 8f + 12f * textScale
    val b = h - 8f - 14f * textScale
    val (first, last) = plumeTimeRange(data, compact, style.mode)
    val lines =
        plumeLines(data, parameter, previous, style.mode, colors).filter { it.key !in style.hidden }
    val band =
        data.mean.takeIf { style.mode != "spaghetti" && "Mean" !in style.hidden }.orEmpty()
    fun convert(v: Double) = parameter.convert(v, units)
    val values =
        lines
            .flatMap { it.series.flatten() }
            .filter { it.timeMillis in first..last }
            .map { convert(it.value) } +
            band.flatMap { listOfNotNull(it.p10, it.p90) }.map(::convert)
    val least =
        when {
            parameter == PlumeParameter.TEMPERATURE || parameter == PlumeParameter.WIND -> 4.0
            parameter.snow -> 1.0
            units.precipitationUnit == PrecipitationUnit.MM -> 2.0
            else -> .1
        }
    val bottom = if (parameter == PlumeParameter.TEMPERATURE) values.minOrNull() ?: 0.0 else 0.0
    val top = max(values.maxOrNull() ?: 0.0, bottom + least)
    val ticks = niceTicks(bottom, top, if (compact) 5 else 6)
    val lo = ticks.first()
    val hi = ticks.last()
    fun x(time: Long) = l + ((time - first).toDouble() / (last - first) * (r - l)).toFloat()
    fun yAt(value: Double) = b - ((value - lo) / (hi - lo) * (b - t)).toFloat()
    fun y(value: Double) = yAt(convert(value))

    val rule = Paint().apply { color = colors.rule.toArgb() }
    val label = chartTextPaint(font, colors.inkSoft.toArgb(), 12f * textScale, 500, 76)
    label.textAlign = Paint.Align.RIGHT
    ticks.zip(tickLabels(ticks, parameter, units)).forEach { (tick, text) ->
        rule.strokeWidth = 1f
        canvas.drawLine(l, yAt(tick), r, yAt(tick), rule)
        canvas.drawText(text, l - 7, yAt(tick) + 4.3f * textScale, label)
    }
    var free = l - 1
    var at = Instant.ofEpochMilli(first).atZone(chartZone(zone)).toLocalDate().atStartOfDay()
    while (true) {
        val time = at.atZone(chartZone(zone)).toInstant().toEpochMilli()
        if (time > last) break
        val midnight = at.hour == 0
        if (time >= first) {
            val left = x(time)
            if (midnight) canvas.drawLine(left, t, left, h - 6, rule)
            val text = if (midnight) plumeTime(time, zone, "EEE") else units.hourOf(time, zone)
            label.textAlign = if (midnight) Paint.Align.LEFT else Paint.Align.CENTER
            label.color = (if (midnight) colors.ink else colors.inkSoft).toArgb()
            val span = label.measureText(text)
            val start = if (midnight) left + 5 else left - span / 2
            if (start > free && start + span <= r + PLOT_RIGHT) {
                canvas.drawText(text, if (midnight) start else left, h - 7, label)
                free = start + span + 6
            }
        }
        at = at.plusHours(12)
    }

    canvas.save()
    canvas.clipRect(l, t - 2, r, b + 2)
    val accent = plumeColor(parameter, colors)
    val area = Paint(Paint.ANTI_ALIAS_FLAG)
    if (parameter == PlumeParameter.TEMPERATURE)
        area.shader =
            LinearGradient(
                0f,
                t,
                0f,
                b,
                IntArray(17) { i ->
                    val value = hi - (hi - lo) * i / 16
                    val celsius = units.temperatureUnit == TemperatureUnit.C
                    temperatureColor(if (celsius) value * 9 / 5 + 32 else value).toArgb()
                },
                null,
                Shader.TileMode.CLAMP,
            )
    else area.color = accent.toArgb()
    fun shade(
        lower: (EnsemblePoint) -> Double?,
        upper: (EnsemblePoint) -> Double?,
        opacity: Float,
    ) {
        val usable = band.filter { lower(it) != null && upper(it) != null }
        if (usable.size < 2) return
        // A single continuous contour avoids winding gaps from the return curve.
        val contour = AndroidPath()
        appendSmooth(contour, usable.map { x(it.timeMillis) to y(upper(it)!!) }, true)
        appendSmooth(
            contour,
            usable.asReversed().map { x(it.timeMillis) to y(lower(it)!!) },
            false,
        )
        contour.close()
        area.alpha = (opacity * 255).roundToInt()
        canvas.drawPath(contour, area)
    }
    // The temperature ramp is pale at mild values, so it needs more coverage than one deep color.
    val strength = if (parameter == PlumeParameter.TEMPERATURE) 2f else 1f
    shade({ it.p10 }, { it.p90 }, .16f * strength)
    shade({ it.p25 }, { it.p75 }, .2f * strength)
    val pen =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    // Listed strongest first, so painted last to first.
    lines.asReversed().forEach { line ->
        line.series.forEach { points ->
            val path =
                smoothPlumePath(
                    points
                        .filter { it.timeMillis in first..last }
                        .map { x(it.timeMillis) to y(it.value) }
                )
            pen.pathEffect = null
            if (line.key == "Mean") {
                pen.color = colors.paper.toArgb()
                pen.strokeWidth = line.width + 2.5f
                canvas.drawPath(path, pen)
            }
            pen.color = line.color.toArgb()
            pen.strokeWidth = line.width
            pen.pathEffect = line.dash?.let { DashPathEffect(it, 0f) }
            canvas.drawPath(path, pen)
        }
    }
    canvas.restore()
    val now = System.currentTimeMillis()
    if (now in first..last) {
        rule.color = colors.edge.toArgb()
        canvas.drawLine(x(now), t - 4, x(now), b, rule)
        label.color = colors.ink.toArgb()
        val half = label.measureText("Now") / 2
        label.textAlign = Paint.Align.CENTER
        canvas.drawText("Now", x(now).coerceIn(l + half, r - half), t - 7, label)
    }
    canvas.restoreToCount(save)
    return { target, cursor ->
        val cursorSave = target.save()
        target.scale(density, density)
        cursor
            ?.takeIf { it in first..last }
            ?.let { time ->
                pen.pathEffect = null
                pen.color = colors.ink.toArgb()
                pen.strokeWidth = 1f
                target.drawLine(x(time), t, x(time), b, pen)
                val dot = Paint(Paint.ANTI_ALIAS_FLAG)
                lines.asReversed().filter { it.key != "MEM" }.forEach { line ->
                    ensembleInterpolate(line.series.single(), time)?.let { value ->
                        val radius = if (line.key == "Mean") 4.5f else 3f
                        dot.color = colors.paper.toArgb()
                        target.drawCircle(x(time), y(value), radius + 1.5f, dot)
                        dot.color = line.color.toArgb()
                        target.drawCircle(x(time), y(value), radius, dot)
                    }
                }
            }
        target.restoreToCount(cursorSave)
    }
}

private fun smoothPlumePath(points: List<Pair<Float, Float>>) =
    AndroidPath().also { appendSmooth(it, points, true) }

private fun appendSmooth(path: AndroidPath, points: List<Pair<Float, Float>>, move: Boolean) {
    if (points.isEmpty()) return
    if (move) path.moveTo(points[0].first, points[0].second)
    else path.lineTo(points[0].first, points[0].second)
    if (points.size == 1) return
    val slopes =
        points.zipWithNext().map { (a, b) ->
            (b.second - a.second) / (b.first - a.first).takeUnless { it == 0f }.let { it ?: 1f }
        }
    val tangents =
        FloatArray(points.size) { i ->
            when (i) {
                0 -> slopes.first()
                points.lastIndex -> slopes.last()
                else -> if (slopes[i - 1] * slopes[i] <= 0) 0f else (slopes[i - 1] + slopes[i]) / 2
            }
        }
    for (i in slopes.indices) {
        if (slopes[i] == 0f) {
            tangents[i] = 0f
            tangents[i + 1] = 0f
        } else {
            val a = tangents[i] / slopes[i]
            val b = tangents[i + 1] / slopes[i]
            val sum = a * a + b * b
            if (sum > 9) {
                val factor = 3 / sqrt(sum)
                tangents[i] = factor * a * slopes[i]
                tangents[i + 1] = factor * b * slopes[i]
            }
        }
        val a = points[i]
        val b = points[i + 1]
        val dx = (b.first - a.first) / 3
        path.cubicTo(
            a.first + dx,
            a.second + dx * tangents[i],
            b.first - dx,
            b.second - dx * tangents[i + 1],
            b.first,
            b.second,
        )
    }
}

