package zone.disinfo.wx.ui

import android.graphics.Canvas as NativeCanvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path as NativePath
import android.graphics.Picture
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*
import zone.disinfo.wx.R
import zone.disinfo.wx.data.*

private const val CHART_HOUR = 3_600_000L
private const val SPIRAL_C = 260f
private const val SPIRAL_INNER = 120f
private const val SPIRAL_OUTER = 220f
private const val SPIRAL_HALF_BAND = 13f
private const val SPIRAL_EDGE = 272f

/**
 * Drawing uses CSS-pixel logical coordinates; density scaling happens once at the Canvas boundary.
 */
@Composable
internal fun chartTypeface(): Typeface {
    val context = LocalContext.current
    return remember(context) {
        ResourcesCompat.getFont(context, R.font.anybody_variable) ?: Typeface.DEFAULT
    }
}

/**
 * Retain the stable chart once per data/style/size change. Cursor state is read only by the
 * returned overlay, so scrubbing composites the cached texture without rasterizing paths and text.
 */
@Composable
internal fun CachedNativeChart(
    modifier: Modifier,
    vararg cacheKeys: Any?,
    buildDrawing: (NativeCanvas, Size) -> (NativeCanvas) -> Unit,
) {
    CachedLayerChart(modifier, *cacheKeys) { canvas, size ->
        val overlay = buildDrawing(canvas, size)
        val drawOverlay: (DrawScope) -> Unit = { scope ->
            overlay(scope.drawContext.canvas.nativeCanvas)
        }
        drawOverlay
    }
}

@Composable
private fun CachedLayerChart(
    modifier: Modifier,
    vararg cacheKeys: Any?,
    buildDrawing: CacheDrawScope.(NativeCanvas, Size) -> (DrawScope) -> Unit,
) {
    val drawing =
        remember(*cacheKeys) {
            Modifier.drawWithCache {
                val picture = Picture()
                val canvas =
                    picture.beginRecording(ceil(size.width).toInt(), ceil(size.height).toInt())
                val overlay = buildDrawing(canvas, size)
                picture.endRecording()
                val background = retainedChartLayer(picture)
                onDrawBehind {
                    drawLayer(background)
                    overlay(this)
                }
            }
        }
    Spacer(modifier.then(drawing))
}

private fun CacheDrawScope.retainedChartLayer(picture: Picture): GraphicsLayer {
    // Offscreen explicitly requests a hardware texture; a retained display list alone still
    // rasterizes these paths on RenderThread during scrubbing. CacheDrawScope owns and releases
    // the layer on invalidation/detach, with no global bitmap cache or manual recycling.
    val layer = obtainGraphicsLayer()
    layer.compositingStrategy = CompositingStrategy.Offscreen
    // Axis labels may overhang a chart edge. Offscreen textures clip at their own bounds,
    // so retain that existing overflow while keeping native-pixel geometry and text resolution.
    val outset = ceil(32f * density).toInt()
    layer.topLeft = IntOffset(-outset, -outset)
    layer.record(
        size = IntSize(ceil(size.width).toInt() + 2 * outset, ceil(size.height).toInt() + 2 * outset)
    ) {
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.translate(outset.toFloat(), outset.toFloat())
        canvas.drawPicture(picture)
        canvas.restore()
    }
    return layer
}

private data class ChartFaceKey(val base: Typeface, val weight: Int, val width: Int)

private val chartFaces = LruCache<ChartFaceKey, Typeface>(48)

private fun chartFace(base: Typeface, weight: Int, width: Int): Typeface {
    val key = ChartFaceKey(base, weight, width)
    return synchronized(chartFaces) {
        chartFaces.get(key)
            ?: Paint()
                .apply {
                    typeface = base
                    fontVariationSettings = "'wght' $weight, 'wdth' $width"
                }
                .typeface
                .also { chartFaces.put(key, it) }
    }
}

internal fun chartTextPaint(
    face: Typeface,
    color: Int,
    size: Float,
    weight: Int = 500,
    width: Int = 96,
    align: Paint.Align = Paint.Align.LEFT,
): Paint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // Typeface instances are immutable; each chart still owns its mutable Paint.
        typeface = chartFace(face, weight, width)
        this.color = color
        textSize = size
        textAlign = align
        fontFeatureSettings = "tnum"
    }

internal fun fill(color: Int) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }

internal fun stroke(color: Int, width: Float, dash: FloatArray? = null) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = width
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        if (dash != null) pathEffect = DashPathEffect(dash, 0f)
    }

internal fun alpha(color: Color, value: Float) = color.copy(alpha = value).toArgb()

internal fun chartZone(zone: String) = runCatching {
    ZoneId.of(zone)
}
    .getOrDefault(ZoneId.of("UTC"))

internal fun chartDay(time: Long, zone: String) =
    Instant.ofEpochMilli(time).atZone(chartZone(zone)).toLocalDate()

internal fun chartWeekday(time: Long, zone: String, now: Long) =
    if (chartDay(time, zone) == chartDay(now, zone)) "Today"
    else
        DateTimeFormatter.ofPattern("EEE", Locale.US)
            .withZone(chartZone(zone))
            .format(Instant.ofEpochMilli(time))

internal fun chartHour(
    time: Long,
    zone: String,
    compact: Boolean = false,
    units: DisplayUnits = Units.IMPERIAL,
) = if (compact) units.hourOf(time, zone) else units.hourText(time, zone)

internal fun chartTemp(f: Double, units: DisplayUnits) = units.toTemp(f)

private fun chartF(v: Double, units: DisplayUnits) =
    if (units.temperatureUnit == TemperatureUnit.C) v * 9 / 5 + 32 else v

internal fun chartRain(v: Double, units: DisplayUnits) = units.precip(v)

internal fun chartWind(hour: WeatherHour, units: DisplayUnits): String {
    val value = hour.windMph ?: return "unavailable"
    val gust = hour.gustMph?.takeIf { it - value >= 5 }
    val unitValue = units.toWind(value)
    val tail = gust?.let { ", gusts ${units.toWind(it).roundToInt()}" }.orEmpty()
    return if (unitValue.roundToInt() == 0) "Calm$tail"
    else "${hour.windFrom?.let { direction(it) + " " }.orEmpty()}${wind(value, units)}$tail"
}

private fun chartCondition(hour: WeatherHour, place: Place?, time: Long): String {
    val qpf = hour.precipIn ?: 0.0
    if (qpf >= .01 || (hour.reflectivityDbz ?: -30.0) >= 20) {
        if ((hour.reflectivityDbz ?: -30.0) >= 50 && hour.snowy != true) return "Thunderstorms"
        if (hour.snowy == true)
            return if (qpf >= .1) "Heavy snow" else if (qpf >= .03) "Snow" else "Light snow"
        return if (qpf >= .3) "Heavy rain" else if (qpf >= .1) "Rain" else "Light rain"
    }
    val night = place?.let { webSunAltitude(time, it.lat, it.lon) < -.8 } ?: false
    return when {
        (hour.cloud ?: 0.0) < 20 -> if (night) "Clear" else "Sunny"
        (hour.cloud ?: 0.0) < 60 -> "Partly cloudy"
        (hour.cloud ?: 0.0) < 90 -> "Mostly cloudy"
        else -> "Overcast"
    }
}

/** Web signal.js lineColor, unlike the unrestricted temperature band ramp. */
fun webLineColor(tempF: Double, dark: Boolean): Color {
    val points =
        arrayOf(
            doubleArrayOf(-10.0, .42, .09, 290.0),
            doubleArrayOf(10.0, .5, .11, 272.0),
            doubleArrayOf(20.0, .55, .10, 262.0),
            doubleArrayOf(32.0, .63, .09, 238.0),
            doubleArrayOf(40.0, .68, .09, 225.0),
            doubleArrayOf(55.0, .79, .07, 170.0),
            doubleArrayOf(65.0, .85, .11, 98.0),
            doubleArrayOf(75.0, .77, .15, 58.0),
            doubleArrayOf(85.0, .65, .19, 34.0),
            doubleArrayOf(95.0, .53, .18, 22.0),
            doubleArrayOf(110.0, .42, .15, 12.0),
        )
    val right = points.indexOfFirst { tempF <= it[0] }
    val v =
        when {
            right == 0 -> points[0].copyOfRange(1, 4)
            right < 0 -> points.last().copyOfRange(1, 4)
            else -> {
                val a = points[right - 1]
                val b = points[right]
                val t = (tempF - a[0]) / (b[0] - a[0])
                DoubleArray(3) { a[it + 1] + (b[it + 1] - a[it + 1]) * t }
            }
        }
    return webOklch(if (dark) max(v[0], .68) else min(v[0], .62), v[1] * 1.2, v[2])
}

internal fun webOklch(l: Double, c: Double, h: Double): Color {
    val a = c * cos(Math.toRadians(h))
    val b = c * sin(Math.toRadians(h))
    val x = (l + .3963377774 * a + .2158037573 * b).pow(3)
    val y = (l - .1055613458 * a - .0638541728 * b).pow(3)
    val z = (l - .0894841775 * a - 1.291485548 * b).pow(3)
    fun gamma(v: Double) =
        (if (v <= .0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - .055)
            .coerceIn(0.0, 1.0)
            .toFloat()
    return Color(
        gamma(4.0767416621 * x - 3.3077115913 * y + .2309699292 * z),
        gamma(-1.2684380046 * x + 2.6097574011 * y - .3413193965 * z),
        gamma(-.0041960863 * x - .7034186147 * y + 1.707614701 * z),
    )
}

/** Taps pin an hour; horizontal motion scrubs immediately, while vertical motion scrolls. */
@Composable
internal fun Modifier.webScrub(
    key: Any?,
    onSelectTime: (Long?) -> Unit,
    timeAt: (Offset, Int, Int) -> Long?,
): Modifier {
    val select by rememberUpdatedState(onSelectTime)
    val lookup by rememberUpdatedState(timeAt)
    return pointerInput(key) {
        val threshold = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var scrolling = false
            var released = false
            var scrubbing = false
            var last = down
            var emitted = false
            var lastTime: Long? = null
            fun publish(point: Offset) {
                val next = lookup(point, size.width, size.height)
                if (!emitted || next != lastTime) {
                    emitted = true
                    lastTime = next
                    select(next)
                }
            }
            // A stationary hold still supports circular spiral exploration. A clearly
            // horizontal drag does not wait for this timer before responding.
            val early =
                withTimeoutOrNull(180L) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        last = change
                        if (change.isConsumed) {
                            scrolling = true
                            break
                        }
                        if (!change.pressed) {
                            change.consume()
                            publish(change.position)
                            released = true
                            break
                        }
                        val movement = change.position - down.position
                        val horizontal = abs(movement.x)
                        val vertical = abs(movement.y)
                        if (vertical > threshold && vertical >= horizontal) {
                            scrolling = true
                            break
                        }
                        if (horizontal > threshold && horizontal > vertical) {
                            change.consume()
                            publish(change.position)
                            scrubbing = true
                            break
                        }
                    }
                    true
                }
            if (!scrolling && !released && (scrubbing || early == null)) {
                if (!scrubbing) publish(last.position)
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    publish(change.position)
                    if (!change.pressed) break
                }
            }
        }
    }
}

@Composable
private fun Modifier.chartKeys(
    rows: List<WeatherHour>,
    selected: Long?,
    now: Long,
    onSelect: (Long?) -> Unit,
): Modifier {
    val keyboardInput = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    return onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (event.key) {
                Key.Escape -> {
                    onSelect(null)
                    true
                }
                Key.DirectionLeft,
                Key.DirectionDown,
                Key.DirectionRight,
                Key.DirectionUp -> {
                    val sign =
                        if (event.key == Key.DirectionLeft || event.key == Key.DirectionDown) -1
                        else 1
                    val value = (selected ?: (now / CHART_HOUR) * CHART_HOUR) + sign * CHART_HOUR
                    onSelect(
                        if (value < (rows.firstOrNull()?.timeMillis ?: now)) null
                        else min(value, rows.lastOrNull()?.timeMillis ?: now)
                    )
                    true
                }
                else -> false
            }
        }
        .focusable(enabled = keyboardInput)
}

internal data class XY(val x: Float, val y: Float)

/** Fritsch–Carlson monotone interpolation, a direct port of forecast.js:191–215. */
internal fun monotone(points: List<XY>): NativePath {
    val path = NativePath()
    if (points.isEmpty()) return path
    path.moveTo(points[0].x, points[0].y)
    if (points.size < 2) return path
    val dx = FloatArray(points.size - 1) { points[it + 1].x - points[it].x }
    val m =
        FloatArray(points.size - 1) {
            if (abs(dx[it]) < .0001f) 0f else (points[it + 1].y - points[it].y) / dx[it]
        }
    val t = FloatArray(points.size)
    t[0] = m[0]
    t[t.lastIndex] = m.last()
    for (i in 1 until points.lastIndex) t[i] =
        if (m[i - 1] * m[i] <= 0) 0f else (m[i - 1] + m[i]) / 2
    for (i in m.indices) {
        if (m[i] == 0f) {
            t[i] = 0f
            t[i + 1] = 0f
        } else {
            val a = t[i] / m[i]
            val b = t[i + 1] / m[i]
            val s = a * a + b * b
            if (s > 9) {
                t[i] = 3 * a / sqrt(s) * m[i]
                t[i + 1] = 3 * b / sqrt(s) * m[i]
            }
        }
    }
    for (i in m.indices) {
        val h = dx[i] / 3
        path.cubicTo(
            points[i].x + h,
            points[i].y + t[i] * h,
            points[i + 1].x - h,
            points[i + 1].y - t[i + 1] * h,
            points[i + 1].x,
            points[i + 1].y,
        )
    }
    return path
}

private fun bandPath(top: List<XY>, bottom: List<XY>): NativePath {
    // Cubic coefficients match monotone(); append without starting a new contour.
    val path = monotone(top)
    if (bottom.isEmpty()) return path
    val pts = bottom.asReversed()
    path.lineTo(pts.first().x, pts.first().y)
    if (pts.size > 1) {
        val dx = FloatArray(pts.size - 1) { pts[it + 1].x - pts[it].x }
        val m =
            FloatArray(dx.size) {
                if (abs(dx[it]) < .0001f) 0f else (pts[it + 1].y - pts[it].y) / dx[it]
            }
        val t = FloatArray(pts.size)
        t[0] = m[0]
        t[t.lastIndex] = m.last()
        for (i in 1 until pts.lastIndex) t[i] =
            if (m[i - 1] * m[i] <= 0) 0f else (m[i - 1] + m[i]) / 2
        for (i in m.indices) {
            if (m[i] == 0f) {
                t[i] = 0f
                t[i + 1] = 0f
            } else {
                val a = t[i] / m[i]
                val b = t[i + 1] / m[i]
                val s = a * a + b * b
                if (s > 9) {
                    t[i] = 3 * a / sqrt(s) * m[i]
                    t[i + 1] = 3 * b / sqrt(s) * m[i]
                }
            }
        }
        for (i in m.indices) {
            val h = dx[i] / 3
            path.cubicTo(
                pts[i].x + h,
                pts[i].y + t[i] * h,
                pts[i + 1].x - h,
                pts[i + 1].y - t[i + 1] * h,
                pts[i + 1].x,
                pts[i + 1].y,
            )
        }
    }
    path.close()
    return path
}

private fun DrawScope.windKey(color: Color) =
    scale(density, Offset.Zero) {
        cachedWindArrow(1f, size.height / density / 2, 270.0, 12f, 5f)
            .draw(drawContext.canvas.nativeCanvas, stroke(color.toArgb(), 2f), fill(color.toArgb()))
    }

private data class HourReading(
    val label: String,
    val value: String,
    val note: String? = null,
    val key: DrawScope.() -> Unit,
)

/** The values under the cursor, which double as the chart's legend. Its height never changes. */
@Composable
private fun HourReadout(
    row: WeatherHour,
    selected: Boolean,
    range: Pair<Double, Double>?,
    hasEnsemble: Boolean,
    place: Place?,
    units: DisplayUnits,
    zone: String,
    nowMillis: Long,
) {
    val colors = Wx.colors
    val wet = (row.precipIn ?: 0.0) >= .01
    val line = row.tempF?.let { webLineColor(it, colors.dark) } ?: colors.inkSoft
    fun DrawScope.strokeKey(color: Color, width: Float, dash: PathEffect? = null) =
        drawLine(
            color,
            Offset(0f, size.height / 2),
            Offset(size.width, size.height / 2),
            width * density,
            pathEffect = dash,
        )
    val readings = buildList {
        add(HourReading("Temperature", degrees(row.tempF, units)) { strokeKey(line, 3f) })
        add(
            HourReading("Dew point", degrees(row.dewpointF, units)) {
                strokeKey(colors.inkSoft, 1.5f, dewDash(density))
            }
        )
        if (hasEnsemble)
            add(
                HourReading(
                    "8 in 10 runs",
                    range?.let { chartTemperatureSpan(it.first, it.second, units) } ?: "--",
                ) {
                    drawRect(line, alpha = FAN_OUTER)
                    drawRect(
                        line,
                        Offset(0f, size.height * .25f),
                        Size(size.width, size.height / 2),
                        alpha = FAN_INNER,
                    )
                }
            )
        add(
            HourReading(
                hourPrecipKind(row) ?: "Precipitation",
                hourPrecipAmount(row, units),
                if (wet) chartCondition(row, place, row.timeMillis) else "",
            ) {
                val color =
                    if (row.snowy == true && wet) colors.snow else colors.rain
                drawRect(color, Offset(size.width * .3f, 0f), Size(size.width * .4f, size.height))
            }
        )
        add(
            HourReading(
                "Cloud cover",
                row.cloud?.let { "${it.roundToInt()}%" } ?: "--",
                row.cloud
                    ?.let {
                        weatherSky(
                            it,
                            place?.let { p ->
                                webSunAltitude(row.timeMillis, p.lat, p.lon) < -.8
                            } ?: false,
                        )
                    }
                    .orEmpty(),
            ) {
                drawRect(colors.ink, alpha = CLOUD_FILL)
                drawLine(colors.inkSoft, Offset.Zero, Offset(size.width, 0f), 1.5f * density)
            }
        )
        val calm = row.windMph?.let { units.toWind(it).roundToInt() == 0 } == true
        add(
            HourReading(
                "Wind",
                if (calm) "Calm"
                else
                    row.windMph?.let {
                        "${row.windFrom?.let { from -> direction(from) + " " }.orEmpty()}${wind(it, units)}"
                    } ?: "--",
                row.gustMph
                    ?.takeIf { it - (row.windMph ?: 0.0) >= 5 }
                    ?.let { "gusts ${units.toWind(it).roundToInt()}" }
                    .orEmpty(),
            ) {
                windKey(colors.wind)
            }
        )
    }
    val clock = chartHour(row.timeMillis, zone, units = units)
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        WebText(
            if (selected) "${chartWeekday(row.timeMillis, zone, nowMillis)} $clock"
            else "This hour, $clock",
            16f,
            84f,
            700,
            maxLines = 1,
        )
        BoxWithConstraints {
            val room = maxWidth.value / LocalDensity.current.fontScale
            val columns = if (room >= 290) 3 else if (room >= 170) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                readings.chunked(columns).forEach { cells ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        cells.forEach { HourCell(it, Modifier.weight(1f), oneLine = columns == 1) }
                        repeat(columns - cells.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HourCell(reading: HourReading, modifier: Modifier, oneLine: Boolean) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(14.dp, 10.dp)) { reading.key(this) }
            WebText(
                reading.label,
                12f,
                modifier = Modifier.padding(start = 6.dp),
                color = Wx.colors.inkSoft,
                maxLines = 1,
            )
            if (oneLine) {
                Spacer(Modifier.weight(1f))
                WebText(reading.value, 20f, 60f, 760, maxLines = 1)
            }
        }
        if (!oneLine) WebText(reading.value, 20f, 60f, 760, maxLines = 1)
        reading.note?.let { WebText(it, 12f, maxLines = 1) }
    }
}

private const val FAN_OUTER = .18f
private const val FAN_INNER = .24f
private const val CLOUD_FILL = .16f

private fun dewDash(scale: Float) = PathEffect.dashPathEffect(floatArrayOf(4 * scale, 3 * scale))

/** The next 48 hours in lanes that share one time axis and one pinned cursor. */
@Composable
fun WebHourlyChart(
    hours: List<WeatherHour>,
    selectedTime: Long?,
    onSelectTime: (Long?) -> Unit,
    units: DisplayUnits,
    zone: String,
    ensemble: List<ChartEnsemblePoint> = emptyList(),
    modifier: Modifier = Modifier,
    nowMillis: Long = System.currentTimeMillis(),
    place: Place? = null,
) {
    val rows =
        remember(hours, nowMillis) {
            hours.filter { it.timeMillis + CHART_HOUR > nowMillis }.take(48)
        }
    val selection = rememberUpdatedState(selectedTime)
    if (rows.size < 2) return
    val face = chartTypeface()
    val colors = Wx.colors
    val density = LocalDensity.current.density
    val textScale = LocalDensity.current.fontScale
    val select by rememberUpdatedState(onSelectTime)
    val selectedRow =
        selectedTime?.let { at ->
            rows.firstOrNull { at >= it.timeMillis && at < it.timeMillis + CHART_HOUR }
        }
    val reading = selectedRow ?: rows.first()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HourReadout(
            reading,
            selectedRow != null,
            ensembleRangeAt(ensemble, reading.timeMillis),
            ensemble.size > 1,
            place,
            units,
            zone,
            nowMillis,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 700.dp
            // Lane titles sit in these gaps, so the gaps grow with the text.
            val grow = max(1f, textScale)
            val plotTop = 22 * grow
            val plotBottom = plotTop + if (wide) 240f else 146f
            val rainTop = plotBottom + 22 * grow
            val rainBottom = rainTop + 42
            val cloudTop = rainBottom + 22 * grow
            val cloudBottom = cloudTop + 36
            val windTop = cloudBottom + 16 * grow
            val windBottom = windTop + 56
            val total = windBottom + 58 * grow
            // Vertical marks stop at each lane so they never strike through its title.
            val lanes =
                listOf(
                    plotTop to plotBottom,
                    rainTop to rainBottom,
                    cloudTop to cloudBottom,
                    windTop to windBottom,
                )
            val left = 8 + 32 * grow
            val right = 14f
            val first = rows.first().timeMillis
            val last = rows.last().timeMillis
            CachedNativeChart(
                Modifier.fillMaxWidth()
                    .height(total.dp)
                    .testTag("web_hourly_chart")
                    .semantics {
                        contentDescription =
                            "Temperature, cloud cover, precipitation and wind in ${units.windLabel} for the next 48 hours"
                        stateDescription =
                            selectedTime?.let {
                                listOfNotNull(
                                    "Selected ${chartWeekday(it, zone, nowMillis)} ${chartHour(it, zone, units = units)}",
                                    selectedRow?.let { hour -> degrees(hour.tempF, units) },
                                    selectedRow?.dewpointF?.let { dew ->
                                        "Dew point ${degrees(dew, units)}"
                                    },
                                    selectedRow?.precipIn?.let { _ ->
                                        hourPrecip(selectedRow, units)
                                    },
                                    selectedRow?.cloud?.let { cloud ->
                                        "${cloud.roundToInt()} percent cloud cover"
                                    },
                                    selectedRow?.let { hour -> "Wind ${chartWind(hour, units)}" },
                                )
                                    .joinToString(", ")
                            } ?: "Current forecast"
                    }
                    .webScrub(rows to left, { select(it) }) { point, width, _ ->
                        val cssX = point.x / density
                        val raw =
                            first.toDouble() +
                                (cssX - left).toDouble() / (width / density - left - right) *
                                    (last - first)
                        (round(raw / CHART_HOUR) * CHART_HOUR).toLong().coerceIn(first, last)
                    }
                    .chartKeys(rows, selectedTime, nowMillis, { select(it) }),
                rows,
                ensemble,
                units,
                zone,
                nowMillis,
                place,
                colors,
                face,
                density,
                textScale,
                wide,
            ) { canvas, size ->
                canvas.save()
                canvas.scale(density, density)
                val width = size.width / density
                val plotW = width - left - right
                val plotEnd = width - right
                val ink = colors.ink
                val local = rows.map { Instant.ofEpochMilli(it.timeMillis).atZone(chartZone(zone)) }
                fun x(time: Long) =
                    left + (time - first).toDouble().div(last - first).toFloat() * plotW
                fun text(
                    size: Float,
                    weight: Int,
                    color: Color = ink,
                    align: Paint.Align = Paint.Align.LEFT,
                ) = chartTextPaint(face, color.toArgb(), size * textScale, weight, align = align)
                val titlePaint = text(12f, 600, colors.inkSoft)
                fun title(laneTop: Float, x: Float, vararg options: String): Float {
                    val value =
                        options.firstOrNull { x + titlePaint.measureText(it) <= width } ?: return x
                    canvas.drawText(value, x, laneTop - 4 * grow, titlePaint)
                    return x + titlePaint.measureText(value)
                }
                val rule = stroke(colors.rule.toArgb(), 1f)

                place?.let {
                    val night = fill(alpha(NIGHT_TINT, if (colors.dark) .2f else .13f))
                    nightSpans(first, last, it).forEach { span ->
                        for ((top, bottom) in lanes)
                            canvas.drawRect(x(span.first), top, x(span.last), bottom, night)
                    }
                }

                val ens = ensemble.filter {
                    it.timeMillis >= first - 3 * CHART_HOUR && it.timeMillis <= last + 3 * CHART_HOUR
                }
                val vals =
                    rows.flatMap { listOfNotNull(it.tempF, it.dewpointF) } +
                        ens.flatMap { listOfNotNull(it.p10, it.p90) }
                var lo = vals.minOrNull()?.let { chartTemp(it, units) } ?: 0.0
                var hi = vals.maxOrNull()?.let { chartTemp(it, units) } ?: 1.0
                val pad = max(1.0, (hi - lo) * .06)
                lo -= pad
                hi += pad
                fun shownY(value: Double) =
                    plotTop + (1 - (value - lo) / (hi - lo)).toFloat() * (plotBottom - plotTop)
                fun y(f: Double) = shownY(chartTemp(f, units))
                val gradient =
                    LinearGradient(
                        0f,
                        plotTop,
                        0f,
                        plotBottom,
                        IntArray(9) { i ->
                            webLineColor(chartF(hi + (lo - hi) * i / 8, units), colors.dark)
                                .toArgb()
                        },
                        FloatArray(9) { it / 8f },
                        Shader.TileMode.CLAMP,
                    )
                val degree = if (units.temperatureUnit == TemperatureUnit.C) "°C" else "°F"
                title(plotTop, left, "Temperature and dew point, $degree", "Temperature, $degree")
                val axis = text(12f, 600)
                val step = if (hi - lo > 24) 10 else if (hi - lo > 12) 5 else 2
                var grid = ceil(lo / step) * step
                while (grid < hi) {
                    val yy = shownY(grid)
                    canvas.drawLine(left, yy, plotEnd, yy, rule)
                    canvas.drawText("${grid.roundToInt()}°", 0f, yy + 4 * grow, axis)
                    grid += step
                }

                if (ens.size > 1) {
                    canvas.save()
                    canvas.clipRect(left, plotTop, plotEnd, plotBottom)
                    fun band(
                        low: (ChartEnsemblePoint) -> Double?,
                        high: (ChartEnsemblePoint) -> Double?,
                        opacity: Float,
                    ) {
                        val contiguous = mutableListOf<ChartEnsemblePoint>()
                        fun paintRun() {
                            if (contiguous.size > 1)
                                canvas.drawPath(
                                    bandPath(
                                        contiguous.map { XY(x(it.timeMillis), y(high(it)!!)) },
                                        contiguous.map { XY(x(it.timeMillis), y(low(it)!!)) },
                                    ),
                                    fill(ink.toArgb()).apply {
                                        shader = gradient
                                        alpha = (opacity * 255).roundToInt()
                                    },
                                )
                            contiguous.clear()
                        }
                        ens.forEach {
                            if (low(it) == null || high(it) == null) paintRun()
                            else contiguous += it
                        }
                        paintRun()
                    }
                    band({ it.p10 }, { it.p90 }, FAN_OUTER)
                    band({ it.p25 }, { it.p75 }, FAN_INNER)
                    canvas.restore()
                }
                fun line(paint: Paint, value: (WeatherHour) -> Double?) {
                    val run = mutableListOf<XY>()
                    fun paintRun() {
                        if (run.size > 1) canvas.drawPath(monotone(run), paint)
                        run.clear()
                    }
                    rows.forEach { r ->
                        value(r)?.let { run += XY(x(r.timeMillis), y(it)) } ?: paintRun()
                    }
                    paintRun()
                }
                line(stroke(colors.inkSoft.toArgb(), 1.5f, floatArrayOf(4f, 3f))) { it.dewpointF }
                line(stroke(ink.toArgb(), 3f).apply { shader = gradient }) { it.tempF }

                val bw = plotW / (rows.size - 1)
                val lane = precipLane(rows, units)
                if (lane.hasRain && lane.hasSnow) {
                    val side = 8 * grow
                    val rate = "${lane.unit} per hour"
                    val names = listOf("Rain", "Snow, as water")
                    val room =
                        left + 2 * (side + 17) + (names + rate).sumOf {
                            titlePaint.measureText(it).toDouble()
                        } <= width
                    var at = left
                    for ((color, name) in
                        listOf(colors.rain, colors.snow) zip
                            if (room) names else listOf("Rain", "Snow")) {
                        val base = rainTop - 4 * grow
                        canvas.drawRect(at, base - side, at + side, base, fill(color.toArgb()))
                        at = title(rainTop, at + side + 5, name) + 12
                    }
                    title(rainTop, at, rate, lane.unit, lane.unit.replace("inches", "in"))
                } else {
                    val name =
                        when {
                            lane.hasRain -> "Rain"
                            lane.hasSnow && lane.depth -> "Snow"
                            lane.hasSnow -> "Snow, as water"
                            else -> "Precipitation"
                        }
                    title(rainTop, left, "$name, ${lane.unit} per hour", "$name, ${lane.unit}")
                }
                canvas.drawLine(left, rainBottom, plotEnd, rainBottom, rule)
                if (lane.hasRain || lane.hasSnow) {
                    canvas.drawLine(left, rainTop, plotEnd, rainTop, rule)
                    canvas.drawText(
                        lane.top.toBigDecimal().stripTrailingZeros().toPlainString(),
                        0f,
                        rainTop + 4 * grow,
                        axis,
                    )
                    val half = max(1.5f, bw * .3f)
                    rows.forEach { r ->
                        lane.amount(r)?.let { amount ->
                            val h = max(2f, (amount / lane.top).toFloat() * (rainBottom - rainTop))
                            canvas.drawRect(
                                max(left, x(r.timeMillis) - half),
                                rainBottom - h,
                                min(plotEnd, x(r.timeMillis) + half),
                                rainBottom,
                                fill((if (r.snowy == true) colors.snow else colors.rain).toArgb()),
                            )
                        }
                    }
                } else
                    canvas.drawText(
                        if (lane.known) "None expected" else "No forecast",
                        (if (nowMillis in first..last) x(nowMillis) else left) + 8,
                        rainBottom - 14,
                        text(12f, 500),
                    )

                title(cloudTop, left, "Cloud cover, %")
                canvas.drawLine(left, cloudTop, plotEnd, cloudTop, rule)
                canvas.drawLine(left, cloudBottom, plotEnd, cloudBottom, rule)
                val cloudFill = fill(alpha(ink, CLOUD_FILL))
                val cloudEdge = stroke(colors.inkSoft.toArgb(), 1.5f)
                val covered = mutableListOf<WeatherHour>()
                fun paintCloud() {
                    if (covered.isEmpty()) return
                    val top = NativePath()
                    covered.forEachIndexed { i, r ->
                        val yy = cloudBottom - (r.cloud!!.coerceIn(0.0, 100.0) * .36).toFloat()
                        val a = max(left, x(r.timeMillis) - bw / 2)
                        if (i == 0) top.moveTo(a, yy) else top.lineTo(a, yy)
                        top.lineTo(min(plotEnd, x(r.timeMillis) + bw / 2), yy)
                    }
                    val area = NativePath(top)
                    area.lineTo(min(plotEnd, x(covered.last().timeMillis) + bw / 2), cloudBottom)
                    area.lineTo(max(left, x(covered.first().timeMillis) - bw / 2), cloudBottom)
                    area.close()
                    canvas.drawPath(area, cloudFill)
                    canvas.drawPath(top, cloudEdge)
                    covered.clear()
                }
                rows.forEach { if (it.cloud == null) paintCloud() else covered += it }
                paintCloud()

                title(windTop, left, "Wind, ${units.windLabel}")
                val shaft = stroke(colors.wind.toArgb(), 2f).apply { strokeCap = Paint.Cap.ROUND }
                val head = fill(colors.wind.toArgb())
                val every = listOf(1, 2, 3, 6).first { bw * it >= 16 || it == 6 }
                rows.forEachIndexed { i, r ->
                    if (local[i].hour % every != 0 || r.windMph == null || r.windFrom == null)
                        return@forEachIndexed
                    val length = 7 + min(r.windMph, 30.0).toFloat() * .55f
                    val a = Math.toRadians(r.windFrom + 180)
                    cachedWindArrow(
                            x(r.timeMillis) - sin(a).toFloat() * length / 2,
                            (windTop + windBottom) / 2 + cos(a).toFloat() * length / 2,
                            r.windFrom,
                            length,
                            5f,
                        )
                        .draw(canvas, shaft, head)
                }

                val speedBase = windBottom + 14 * grow
                val hourBase = speedBase + 20 * grow
                val dayBase = hourBase + 18 * grow
                val hourPaint = text(12f, 600, align = Paint.Align.CENTER)
                val nowInRange = nowMillis in first..last
                val nowX = x(nowMillis)
                var clear = -Float.MAX_VALUE
                fun column(row: WeatherHour, at: Float, label: String, paint: Paint) {
                    val half = paint.measureText(label) / 2
                    if (at - half < clear || at + half > width) return
                    canvas.drawText(label, at, hourBase, paint)
                    canvas.drawText(
                        row.windMph?.let { units.toWind(it).roundToInt().toString() } ?: "--",
                        at,
                        speedBase,
                        text(
                            12f,
                            if ((row.windMph ?: 0.0) >= 15) 800 else 500,
                            align = Paint.Align.CENTER,
                        ),
                    )
                    clear = at + half + 2
                }
                if (nowInRange)
                    column(rows.first(), nowX, "Now", text(12f, 850, align = Paint.Align.CENTER))
                val widest =
                    hourPaint.measureText(if (units.clockFormat == ClockFormat.H24) "00" else "12AM")
                val tick = listOf(3, 6, 12, 24).first { bw * it >= widest + 2 || it == 24 }
                rows.forEachIndexed { i, r ->
                    if (local[i].hour % tick == 0)
                        column(
                            r,
                            x(r.timeMillis),
                            chartHour(r.timeMillis, zone, true, units),
                            hourPaint,
                        )
                }

                val dayPaint = text(13f, 700)
                val midnights =
                    generateSequence(local.first().toLocalDate().plusDays(1)) { it.plusDays(1) }
                        .map { it.atStartOfDay(chartZone(zone)).toInstant().toEpochMilli() }
                        .takeWhile { it <= last }
                        .toList()
                (listOf(first) + midnights).forEachIndexed { i, start ->
                    val from = if (i == 0) 0f else x(start) - widest / 2
                    val until = midnights.getOrNull(i)?.let { x(it) - widest / 2 - 6 } ?: width
                    if (i > 0)
                        for ((top, bottom) in lanes)
                            canvas.drawLine(x(start), top, x(start), bottom, rule)
                    val names =
                        if (chartDay(start, zone) == chartDay(nowMillis, zone)) listOf("Today")
                        else
                            listOf("EEEE", "EEE").map {
                                DateTimeFormatter.ofPattern(it, Locale.US)
                                    .withZone(chartZone(zone))
                                    .format(Instant.ofEpochMilli(start))
                            }
                    names
                        .firstOrNull { from + dayPaint.measureText(it) <= until }
                        ?.let { canvas.drawText(it, from, dayBase, dayPaint) }
                }

                if (nowInRange) {
                    // Some API27 hardware Canvas paths lose DashPathEffect on drawLine.
                    // Explicit source-sized segments keep the 3px dash / 4px gap exact.
                    val nowPaint = stroke(ink.toArgb(), 1.5f)
                    for ((top, bottom) in lanes) {
                        var dashStart = top
                        while (dashStart < bottom) {
                            val dashEnd = min(dashStart + 3f, bottom)
                            canvas.drawLine(nowX, dashStart, nowX, dashEnd, nowPaint)
                            dashStart += 7f
                        }
                    }
                }
                canvas.restore()
                val cursor = stroke(ink.toArgb(), 2f)
                val halo = fill(colors.paper.toArgb())
                val dot = fill(ink.toArgb())
                val dewDot = fill(colors.inkSoft.toArgb())
                val drawOverlay: (NativeCanvas) -> Unit = draw@{ target ->
                    val at = selection.value ?: return@draw
                    val r =
                        rows.firstOrNull { at >= it.timeMillis && at < it.timeMillis + CHART_HOUR }
                            ?: return@draw
                    val xx = x(r.timeMillis)
                    target.save()
                    target.scale(density, density)
                    for ((top, bottom) in lanes) target.drawLine(xx, top, xx, bottom, cursor)
                    r.dewpointF?.let {
                        target.drawCircle(xx, y(it), 5f, halo)
                        target.drawCircle(xx, y(it), 3.5f, dewDot)
                    }
                    r.tempF?.let {
                        target.drawCircle(xx, y(it), 7.5f, halo)
                        target.drawCircle(xx, y(it), 5.5f, dot)
                    }
                    target.restore()
                }
                drawOverlay
            }
        }
        WebText(
            listOfNotNull(
                    "Drag across to read any hour.",
                    "Shaded hours are night.".takeIf { place != null },
                    "Arrows point the way the wind is blowing.",
                )
                .joinToString(" "),
            12f,
            color = colors.inkSoft,
        )
    }
}

fun ensembleRangeAt(points: List<ChartEnsemblePoint>, time: Long): Pair<Double, Double>? {
    val i = points.indexOfFirst { it.timeMillis >= time }
    if (i < 0) return null
    val b = points[i]
    if (b.timeMillis == time) return if (b.p10 != null && b.p90 != null) b.p10 to b.p90 else null
    if (i == 0) return null
    val a = points[i - 1]
    val loA = a.p10 ?: return null
    val loB = b.p10 ?: return null
    val hiA = a.p90 ?: return null
    val hiB = b.p90 ?: return null
    val t = (time - a.timeMillis).toDouble() / (b.timeMillis - a.timeMillis)
    return (loA + (loB - loA) * t) to (hiA + (hiB - hiA) * t)
}

private fun spiralRadius(s: Double) = SPIRAL_INNER + s / 48 * (SPIRAL_OUTER - SPIRAL_INNER)

/** Where free space ends in the dial's centre, [s] hours clockwise from the top. */
internal fun dialInnerEdge(s: Double) = spiralRadius(s) - SPIRAL_HALF_BAND - 4

private fun spiralPoint(radius: Double, s: Double): XY {
    val a = (s % 24) / 24 * 2 * PI - PI / 2
    return XY((SPIRAL_C + radius * cos(a)).toFloat(), (SPIRAL_C + radius * sin(a)).toFloat())
}

private fun spiralShape(
    sa: Double,
    sb: Double,
    rIn: (Double) -> Double,
    rOut: (Double) -> Double,
    n: Int = 6,
): NativePath {
    val path = NativePath()
    for (i in 0..n) {
        val s = sa + (sb - sa) * i / n
        val p = spiralPoint(rIn(if (i == n) s - 1e-6 else s), s)
        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
    }
    for (i in n downTo 0) {
        val s = sa + (sb - sa) * i / n
        val p = spiralPoint(rOut(if (i == n) s - 1e-6 else s), s)
        path.lineTo(p.x, p.y)
    }
    path.close()
    return path
}

private data class SpiralHour(
    val row: WeatherHour,
    val observed: Boolean,
    val sa: Double,
    val sb: Double,
    val night: Boolean,
)

private fun valueAt(points: List<Pair<Long, Double?>>, time: Long): Double? {
    val i = points.indexOfFirst { it.first >= time }
    if (i < 0) return null
    if (points[i].first == time) return points[i].second
    if (i == 0) return null
    val a = points[i - 1]
    val b = points[i]
    val av = a.second ?: return null
    val bv = b.second ?: return null
    if (b.first - a.first > 3 * CHART_HOUR) return null
    return av + (bv - av) * (time - a.first).toDouble() / (b.first - a.first)
}

private fun spiralDrop(x: Float, y: Float, r: Float) =
    NativePath().apply {
        moveTo(x, y - 1.75f * r)
        cubicTo(x + .55f * r, y - .95f * r, x + r, y - .35f * r, x + r, y + .15f * r)
        arcTo(RectF(x - r, y + .15f * r - r, x + r, y + .15f * r + r), 0f, 180f, false)
        cubicTo(x - r, y - .35f * r, x - .55f * r, y - .95f * r, x, y - 1.75f * r)
        close()
    }

/** Six arms, the same mark the weather glyph uses for snow. */
private fun spiralFlake(x: Float, y: Float, r: Float) =
    NativePath().apply {
        for (arm in 0..2) {
            val a = PI / 2 + arm * PI / 3
            val dx = (r * cos(a)).toFloat()
            val dy = (r * sin(a)).toFloat()
            moveTo(x - dx, y - dy)
            lineTo(x + dx, y + dy)
        }
    }

private data class CachedSpiralSegment(val path: NativePath, val fill: Paint, val edge: Paint)

private data class CachedSpiralMark(
    val path: NativePath,
    val halo: Paint,
    val paint: Paint,
    val fraction: Double,
)

private data class CachedSpiralHighlight(val path: NativePath, val paint: Paint)

private data class CachedWindArrow(
    val x: Float,
    val y: Float,
    val x2: Float,
    val y2: Float,
    val head: NativePath,
) {
    fun draw(canvas: NativeCanvas, shaftPaint: Paint, headPaint: Paint) {
        canvas.drawLine(x, y, x2, y2, shaftPaint)
        canvas.drawPath(head, headPaint)
    }
}

private fun cachedWindArrow(
    x: Float,
    y: Float,
    from: Double,
    len: Float,
    head: Float,
): CachedWindArrow {
    val a = Math.toRadians(from + 180)
    val ux = sin(a).toFloat()
    val uy = -cos(a).toFloat()
    val x2 = x + ux * len
    val y2 = y + uy * len
    val bx = x2 - ux * head
    val by = y2 - uy * head
    val px = -uy * head * .55f
    val py = ux * head * .55f
    val path =
        NativePath().apply {
            moveTo(x2 + ux * 1.5f, y2 + uy * 1.5f)
            lineTo(bx + px, by + py)
            lineTo(bx - px, by - py)
            close()
        }
    return CachedWindArrow(x, y, x2, y2, path)
}

/** Places whose dial has already swept in; a lazy list forgets item state on every scroll. */
private val revealedDials = mutableSetOf<String>()

private const val DIAL_TABLE_X = -10f
private const val DIAL_TABLE_Y = 6f
private val NIGHT_TINT = webOklch(.5, .09, 262.0)

internal data class DialPlates(
    val sky: Color,
    val night: Color,
    val cloud: Color,
    val cloudNight: Color,
)

internal fun dialPlates(dark: Boolean) =
    if (dark)
        DialPlates(
            webOklch(.38, .04, 240.0),
            webOklch(.2, .04, 266.0),
            webOklch(.45, .03, 240.0),
            webOklch(.26, .035, 264.0),
        )
    else
        DialPlates(
            webOklch(.89, .055, 232.0),
            NIGHT_TINT,
            webOklch(.97, .014, 234.0),
            webOklch(.57, .07, 262.0),
        )

/** Two turns of a day: observed inside, forecast outside, with the shared hour cursor. */
@Composable
fun WebTemperatureSpiral(
    history: List<WeatherHour>,
    hours: List<WeatherHour>,
    observation: Observation?,
    place: Place,
    selectedTime: Long?,
    onSelectTime: (Long?) -> Unit,
    units: DisplayUnits,
    zone: String,
    modifier: Modifier = Modifier,
    nowMillis: Long = System.currentTimeMillis(),
    animate: Boolean = true,
) {
    val face = chartTypeface()
    val colors = Wx.colors
    val ink = colors.ink
    val paper = colors.paper
    val dark = colors.dark
    val textScale = LocalDensity.current.run { fontScale * density }
    val future =
        remember(hours, nowMillis) {
            hours.filter { it.timeMillis + CHART_HOUR > nowMillis }.take(26)
        }
    val t0 = nowMillis - 24 * CHART_HOUR
    val past =
        remember(history, t0) {
            history.filter { it.timeMillis + CHART_HOUR > t0 }.sortedBy { it.timeMillis }
        }
    val ahead =
        remember(future, nowMillis) {
            future.filter { it.timeMillis < nowMillis + 24 * CHART_HOUR }
        }
    val selection = rememberUpdatedState(selectedTime)
    val select by rememberUpdatedState(onSelectTime)
    val progress =
        remember(place.id) {
            val sweep =
                animate &&
                    android.animation.ValueAnimator.areAnimatorsEnabled() &&
                    revealedDials.add(place.id)
            Animatable(if (sweep) 0f else 1f)
        }
    LaunchedEffect(place.id) {
        progress.animateTo(1f, tween(600, easing = CubicBezierEasing(.4f, 0f, .2f, 1f)))
    }
    val last = future.getOrNull(min(future.lastIndex.coerceAtLeast(0), 24))?.timeMillis ?: nowMillis
    val rowsForKeys = remember(future) { future.take(25) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Layout(
            content = {
                CachedLayerChart(
                    Modifier.fillMaxWidth()
                        .aspectRatio(600f / 612f)
                        .testTag("web_temperature_spiral")
                        .semantics {
                            contentDescription =
                                "The last 24 hours observed and the next 24 forecast, as a spiral colored by temperature"
                            stateDescription =
                                selectedTime?.let {
                                    listOfNotNull(
                                            "Selected ${chartWeekday(it, zone, nowMillis)} ${chartHour(it, zone, units = units)}",
                                            weatherRowAt(future, it)?.let { row -> degrees(row.tempF, units) },
                                        )
                                        .joinToString(", ")
                                } ?: "Current forecast"
                        }
                        .webScrub(place.id, { select(it) }) { point, width, height ->
                            val x = -40 + point.x / width * 600
                            val y = -40 + point.y / height * 612
                            val dx = x - SPIRAL_C
                            val dy = y - SPIRAL_C
                            val r = hypot(dx, dy)
                            if (r < SPIRAL_INNER - 20 || future.isEmpty()) null
                            else {
                                var a = atan2(dy, dx) + PI / 2
                                if (a < 0) a += 2 * PI
                                val fraction = a / (2 * PI)
                                val inner = spiralRadius(24 * fraction)
                                val outer = spiralRadius(24 + 24 * fraction)
                                val s =
                                    if (abs(r - inner) < abs(r - outer)) 24 * fraction else 24 + 24 * fraction
                                val time = t0 + (s * CHART_HOUR).toLong()
                                if (time < nowMillis) null
                                else
                                    ((time / CHART_HOUR) * CHART_HOUR).coerceIn(future.first().timeMillis, last)
                            }
                        }
                        .chartKeys(rowsForKeys, selectedTime, nowMillis, { select(it) }),
                    history,
                    hours,
                    observation,
                    place,
                    units,
                    zone,
                    nowMillis,
                    colors,
                    textScale,
                    face,
                ) { canvas, size ->
                    canvas.save()
                    val scale = size.width / 600f
                    canvas.scale(scale, scale)
                    canvas.translate(40f, 40f)
                    canvas.drawCircle(SPIRAL_C, SPIRAL_C, SPIRAL_EDGE, fill(colors.sunk.toArgb()))
                    val rIn: (Double) -> Double = { spiralRadius(it) + SPIRAL_HALF_BAND + 2 }
                    val rOut: (Double) -> Double = {
                        if (it < 24) spiralRadius(it + 24) - SPIRAL_HALF_BAND - 2 else SPIRAL_EDGE.toDouble()
                    }
                    val plates = dialPlates(dark)
                    canvas.drawPath(spiralShape(0.0, 24.0, rIn, rOut, 96), fill(plates.sky.toArgb()))
                    canvas.drawPath(spiralShape(24.0, 48.0, rIn, rOut, 96), fill(plates.sky.toArgb()))
                    // Night plates are clock-hour based, independent of missing station reports.
                    for ((lo, hi) in listOf(0.0 to 24.0, 24.0 to 48.0)) {
                        var start: Double? = null
                        var end = lo
                        fun flush() {
                            start?.let {
                                canvas.drawPath(
                                    spiralShape(it, end, rIn, rOut, max(2, ((end - it) * 4).roundToInt())),
                                    fill(plates.night.toArgb()),
                                )
                            }
                            start = null
                        }
                        var time = (t0 / CHART_HOUR) * CHART_HOUR
                        while (time < nowMillis + 24 * CHART_HOUR) {
                            val s = (time - t0).toDouble() / CHART_HOUR
                            val sa = max(lo, s)
                            val sb = min(hi, s + 1)
                            if (sb > sa) {
                                val night = webSunAltitude(time + CHART_HOUR / 2, place.lat, place.lon) < -.8
                                if (night) {
                                    if (start == null) start = sa
                                    end = sb
                                } else flush()
                            }
                            time += CHART_HOUR
                        }
                        flush()
                    }
                    val wedges = buildList {
                        fun addHour(row: WeatherHour, observed: Boolean) {
                            val s = (row.timeMillis - t0).toDouble() / CHART_HOUR
                            val sa = max(if (observed) 0.0 else 24.0, s)
                            val sb = min(if (observed) 24.0 else 48.0, s + 1)
                            if (sb - sa >= .1)
                                add(
                                    SpiralHour(
                                        row,
                                        observed,
                                        sa,
                                        sb,
                                        webSunAltitude(row.timeMillis + CHART_HOUR / 2, place.lat, place.lon) <
                                            -.8,
                                    )
                                )
                        }
                        past.forEach { addHour(it, true) }
                        future.forEach { addHour(it, false) }
                    }
                    wedges.forEach { hour ->
                        hour.row.cloud
                            ?.coerceIn(0.0, 100.0)
                            ?.takeIf { it > 0 }
                            ?.let { cloud ->
                                canvas.drawPath(
                                    spiralShape(
                                        hour.sa + .03,
                                        hour.sb - .03,
                                        { s -> rOut(s) - (rOut(s) - rIn(s)) * cloud / 100 },
                                        rOut,
                                    ),
                                    fill((if (hour.night) plates.cloudNight else plates.cloud).toArgb()),
                                )
                            }
                    }
                    val pastPoints =
                        past.filter { it.tempF != null }.map { it.timeMillis + CHART_HOUR / 2 to it.tempF }
                    val futurePoints = future.map { it.timeMillis to it.tempF }
                    val observed = observation?.tempF ?: future.firstOrNull()?.tempF
                    fun temperature(s: Double): Double? {
                        val t = t0 + (s * CHART_HOUR).toLong()
                        if (s >= 23.999)
                            return if (s <= 24.25) observed ?: valueAt(futurePoints, t)
                            else valueAt(futurePoints, t)
                        val lastObs = pastPoints.lastOrNull()
                        if (
                            lastObs != null &&
                                t > lastObs.first &&
                                observed != null &&
                                nowMillis - lastObs.first <= 3 * CHART_HOUR
                        )
                            return lastObs.second!! +
                                (observed - lastObs.second!!) * (t - lastObs.first).toDouble() /
                                    (nowMillis - lastObs.first)
                        val firstObs = pastPoints.firstOrNull()
                        if (firstObs != null && t < firstObs.first && firstObs.first - t <= 2 * CHART_HOUR)
                            return firstObs.second
                        return valueAt(pastPoints, t)
                    }
                    val track = NativePath()
                    for (q in 0..192) {
                        val p = spiralPoint(spiralRadius(q / 4.0), q / 4.0)
                        if (q == 0) track.moveTo(p.x, p.y) else track.lineTo(p.x, p.y)
                    }
                    val outline = NativePath()
                    stroke(ink.toArgb(), 44f).apply { strokeCap = Paint.Cap.ROUND }.getFillPath(track, outline)
                    val depth = 5.0
                    val back = (SPIRAL_HALF_BAND * SPIRAL_HALF_BAND - depth * depth) / (2 * depth)
                    val startPoint = spiralPoint(SPIRAL_INNER.toDouble(), 0.0)
                    val startCutout =
                        NativePath().apply {
                            addCircle(
                                (startPoint.x - back).toFloat(),
                                startPoint.y,
                                (back + depth).toFloat(),
                                NativePath.Direction.CW,
                            )
                        }
                    val missing = if (dark) Color(0xff3a3834) else Color(0xffdcd7cb)
                    val segments =
                        List(192) { q ->
                            val a = q / 4.0
                            val b = min(48.0, (q + 1) / 4.0 + .04)
                            val color =
                                (temperature(a + .125)?.let { temperatureColor(it) } ?: missing).toArgb()
                            val segment =
                                spiralShape(
                                    a,
                                    b,
                                    { spiralRadius(it) - SPIRAL_HALF_BAND },
                                    { spiralRadius(it) + SPIRAL_HALF_BAND },
                                    1,
                                )
                            CachedSpiralSegment(segment, fill(color), stroke(color, .6f))
                        }
                    val endPoint = spiralPoint(SPIRAL_OUTER.toDouble(), 48.0)
                    val endPaint = fill((temperature(47.9)?.let { temperatureColor(it) } ?: missing).toArgb())
                    val rainPaint = fill(colors.rain.toArgb())
                    val untypedPaint = fill(colors.inkSoft.toArgb())
                    val rainHalo = stroke(paper.toArgb(), 4f)
                    val snowPaint = stroke(colors.snow.toArgb(), 3f).apply { strokeCap = Paint.Cap.ROUND }
                    val snowHalo = stroke(paper.toArgb(), 7f).apply { strokeCap = Paint.Cap.ROUND }
                    val marks = buildList {
                        fun mark(row: WeatherHour) {
                            val inches = row.precipIn ?: return
                            val s = (row.timeMillis - t0).toDouble() / CHART_HOUR
                            if (inches < .01 || s < 0 || s >= 48) return
                            val p = spiralPoint(spiralRadius(s + .5), s + .5)
                            val r = (3 + min(1.0, sqrt(inches / .25)) * 5.5).toFloat()
                            if (row.snowy == true)
                                add(
                                    CachedSpiralMark(
                                        spiralFlake(p.x, p.y, r + 2),
                                        snowHalo,
                                        snowPaint,
                                        s / 48,
                                    )
                                )
                            else
                                add(
                                    CachedSpiralMark(
                                        spiralDrop(p.x, p.y, r),
                                        rainHalo,
                                        if (untypedPrecip(row)) untypedPaint else rainPaint,
                                        s / 48,
                                    )
                                )
                        }
                        past.forEach { if (it.timeMillis < nowMillis) mark(it) }
                        future.forEach { if (it.timeMillis >= nowMillis) mark(it) }
                    }
                    fun windPaints(color: Color) =
                        stroke(color.toArgb(), 2f).apply { strokeCap = Paint.Cap.ROUND } to fill(color.toArgb())
                    val dayWind = windPaints(colors.wind)
                    val nightWind = windPaints(if (dark) colors.wind else paper)
                    val winds = wedges.mapNotNull { hour ->
                        val h = hour.row
                        val mph = h.windMph
                        val dir = h.windFrom
                        if (mph == null || dir == null || mph < .5) null
                        else {
                            val sm = (hour.sa + hour.sb) / 2
                            val dep = min(13.0, (rOut(sm) - rIn(sm)) * .45)
                            val p = spiralPoint(rOut(sm) - dep / 2, sm)
                            val len =
                                if (hour.observed) min(6 + min(mph, 30.0) * .5, dep + 4)
                                else 6 + min(mph, 30.0) * 1.2
                            val a = Math.toRadians(dir + 180)
                            cachedWindArrow(
                                (p.x - sin(a) * len / 2).toFloat(),
                                (p.y + cos(a) * len / 2).toFloat(),
                                dir,
                                len.toFloat(),
                                if (hour.observed) 4.5f else 6f,
                            ) to (if (hour.night) nightWind else dayWind)
                        }
                    }
                    canvas.restore()
                    val foreground = Picture()
                    val foregroundCanvas =
                        foreground.beginRecording(ceil(size.width).toInt(), ceil(size.height).toInt())
                    foregroundCanvas.scale(scale, scale)
                    foregroundCanvas.translate(40f, 40f)
                    val nowPoint = spiralPoint(spiralRadius(24.0), 24.0)
                    foregroundCanvas.drawCircle(nowPoint.x, nowPoint.y, 7f, fill(paper.toArgb()))
                    foregroundCanvas.drawCircle(nowPoint.x, nowPoint.y, 7f, stroke(ink.toArgb(), 3f))
                    val nowPaint =
                        chartTextPaint(
                            face,
                            ink.toArgb(),
                            12f * textScale / scale,
                            800,
                            align = Paint.Align.CENTER,
                        )
                    val nowBase = nowPoint.y - 14 - nowPaint.descent()
                    val nowHalf = nowPaint.measureText("Now") / 2 + 5
                    foregroundCanvas.drawRect(
                        nowPoint.x - nowHalf,
                        nowBase + nowPaint.ascent(),
                        nowPoint.x + nowHalf,
                        nowBase + nowPaint.descent(),
                        fill(paper.toArgb()),
                    )
                    foregroundCanvas.drawText("Now", nowPoint.x, nowBase, nowPaint)
                    foreground.endRecording()
                    val highlights =
                        wedges.filter { !it.observed && it.row.tempF != null }.associate { hour ->
                            hour.row.timeMillis to
                                CachedSpiralHighlight(
                                    spiralShape(hour.sa, hour.sb, rIn, rOut),
                                    fill(temperatureColor(hour.row.tempF).copy(alpha = .4f).toArgb()),
                                )
                        }
                    val drawForecast: (NativeCanvas, Float) -> Unit = { target, reveal ->
                        target.save()
                        target.scale(scale, scale)
                        target.translate(40f, 40f)
                        target.save()
                        target.clipPath(outline)
                        target.clipOutPath(startCutout)
                        for (q in segments.indices) {
                            if (q / 192f > reveal) break
                            val segment = segments[q]
                            target.drawPath(segment.path, segment.fill)
                            target.drawPath(segment.path, segment.edge)
                        }
                        if (reveal >= .999f)
                            target.drawCircle(endPoint.x, endPoint.y, SPIRAL_HALF_BAND, endPaint)
                        for (mark in marks) if (mark.fraction <= reveal) target.drawPath(mark.path, mark.halo)
                        for (mark in marks) if (mark.fraction <= reveal) target.drawPath(mark.path, mark.paint)
                        target.restore()
                        for ((arrow, paints) in winds) arrow.draw(target, paints.first, paints.second)
                        target.restore()
                        target.drawPicture(foreground)
                    }
                    val finishedForecast = Picture()
                    val finishedCanvas =
                        finishedForecast.beginRecording(ceil(size.width).toInt(), ceil(size.height).toInt())
                    drawForecast(finishedCanvas, 1f)
                    finishedForecast.endRecording()
                    val forecastLayer = retainedChartLayer(finishedForecast)
                    val selectionPaint = stroke(ink.toArgb(), 2.5f)
                    val drawOverlay: (DrawScope) -> Unit = { scope ->
                        // Read animation/cursor state only in draw. The finished forecast keeps a separate
                        // texture so the selection wedge can still sit below the band, arrows and labels.
                        val reveal = progress.value
                        val target = scope.drawContext.canvas.nativeCanvas
                        val selected = selection.value
                        target.save()
                        target.scale(scale, scale)
                        target.translate(40f, 40f)
                        selected?.let { at ->
                            highlights[(at / CHART_HOUR) * CHART_HOUR]?.let { highlight ->
                                target.drawPath(highlight.path, highlight.paint)
                            }
                        }
                        target.restore()
                        if (reveal >= 1f) scope.drawLayer(forecastLayer)
                        else drawForecast(target, reveal)
                        target.save()
                        target.scale(scale, scale)
                        target.translate(40f, 40f)
                        selected?.let { at ->
                            val s0 = 24 + (at - nowMillis).toDouble() / CHART_HOUR
                            if (s0 >= 23 && s0 <= 48) {
                                val sv = min(47.9, (max(24.0, s0) + min(48.0, s0 + 1)) / 2)
                                val p = spiralPoint(spiralRadius(sv), sv)
                                target.drawCircle(p.x, p.y, 8f, selectionPaint)
                            }
                        }
                        target.restore()
                    }
                    drawOverlay
                }
                DialTable(remember(past, ahead, units) { dialReadings(past, ahead, units) })
            }
        ) { (dial, table), constraints ->
            val circle = dial.measure(constraints)
            val center = table.measure(Constraints(maxWidth = constraints.maxWidth))
            val unit = circle.width / 600f
            // The columns are wider than the figures at the four corners.
            val slack = 14.sp.toPx()
            val inside =
                fitsDial(
                    ((center.width - slack) / unit).toDouble(),
                    (center.height / unit).toDouble(),
                    DIAL_TABLE_X.toDouble(),
                    DIAL_TABLE_Y.toDouble(),
                )
            layout(circle.width, circle.height + if (inside) 0 else center.height + 8.dp.roundToPx()) {
                circle.place(0, 0)
                if (inside)
                    center.place(
                        ((300 + DIAL_TABLE_X) * unit - center.width / 2f).roundToInt(),
                        ((300 + DIAL_TABLE_Y) * unit - center.height / 2f).roundToInt(),
                    )
                else center.place((circle.width - center.width) / 2, circle.height)
            }
        }
        DialKey(past, ahead, units)
    }
}

@Composable
private fun DialTable(readings: List<DialReading>) {
    val spoken = { side: (DialReading) -> String ->
        readings.joinToString { "${it.label} ${side(it).replace("—", "not known")}" }
    }
    val scale = LocalDensity.current.fontScale
    val side = if (readings.any { max(it.past.length, it.next.length) > 5 }) 54.dp else 44.dp
    @Composable
    fun line(left: @Composable () -> Unit, middle: String, right: @Composable () -> Unit) =
        Row {
            Box(Modifier.width(side * scale).alignByBaseline(), Alignment.Center) { left() }
            Box(Modifier.width(38.dp * scale).alignByBaseline(), Alignment.Center) {
                WebText(middle, 12f, 84f, color = Wx.colors.inkSoft, lineHeight = 15f, maxLines = 1)
            }
            Box(Modifier.width(side * scale).alignByBaseline(), Alignment.Center) { right() }
        }
    Column(
        Modifier.clearAndSetSemantics {
            contentDescription =
                "Past 24 hours: ${spoken { it.past }}. Next 24 hours: ${spoken { it.next }}."
        }
    ) {
        line(
            { WebText("Past", 12f, 84f, 700, lineHeight = 15f) },
            "24 h",
            { WebText("Next", 12f, 84f, 700, lineHeight = 15f) },
        )
        readings.forEach {
            line(
                { WebText(it.past, 18f, 56f, 800, lineHeight = 21f, maxLines = 1) },
                it.label,
                { WebText(it.next, 18f, 56f, 800, lineHeight = 21f, maxLines = 1) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DialKey(past: List<WeatherHour>, ahead: List<WeatherHour>, units: DisplayUnits) {
    val colors = Wx.colors
    val plates = dialPlates(colors.dark)
    val temps = (past + ahead).mapNotNull { it.tempF }
    val wet = (past + ahead).filter { (it.precipIn ?: 0.0) >= .01 }
    val untyped = wet.any(::untypedPrecip)
    val snow = wet.any { it.snowy == true }
    @Composable
    fun item(label: String, width: Int = 14, mark: DrawScope.() -> Unit) =
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(width.dp, 12.dp)) { mark() }
            WebText(label, 12f, modifier = Modifier.padding(start = 6.dp), color = colors.inkSoft)
        }
    fun DrawScope.path(path: NativePath, paint: Paint) =
        scale(density, Offset.Zero) { drawContext.canvas.nativeCanvas.drawPath(path, paint) }
    Column(
        Modifier.semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WebText(
            "Read clockwise from the top. The inner turn is the past 24 hours, the outer turn is the next 24." +
                (if (snow || untyped) " Precip counts snow as melted water." else "") +
                if (past.isEmpty()) " Station readings for the past day are not available." else "",
            13f,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (temps.isNotEmpty()) {
                val low = temps.min()
                val high = temps.max()
                item("Temperature, ${degrees(low, units)} to ${degrees(high, units)}", 32) {
                    drawRect(
                        Brush.horizontalGradient(
                            List(9) { temperatureColor(low + (high - low) * it / 8) }
                        )
                    )
                }
            }
            if (wet.any { it.snowy != true && !untypedPrecip(it) })
                item("Rain") { path(spiralDrop(7f, 7.5f, 4f), fill(colors.rain.toArgb())) }
            if (untyped)
                item("Rain or snow") {
                    path(spiralDrop(7f, 7.5f, 4f), fill(colors.inkSoft.toArgb()))
                }
            if (snow)
                item("Snow") {
                    path(
                        spiralFlake(7f, 6f, 5f),
                        stroke(colors.snow.toArgb(), 2f).apply { strokeCap = Paint.Cap.ROUND },
                    )
                }
            fun DrawScope.outline() = drawRect(colors.edge, style = Stroke(density))
            item("Night") {
                drawRect(plates.night)
                outline()
            }
            item("Cloud cover") {
                drawRect(plates.sky)
                drawRect(plates.cloud, size = Size(size.width, size.height * .6f))
                outline()
            }
            item("Wind") { windKey(colors.wind) }
        }
    }
}

private fun chartTemperatureSpan(low: Double, high: Double, units: DisplayUnits): String {
    val a = degrees(low, units)
    val b = degrees(high, units)
    if (a == b) return b
    val l = a.removeSuffix("°")
    return if (l.startsWith("-") || b.startsWith("-")) "$l to $b" else "$l–$b"
}
